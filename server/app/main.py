from contextlib import asynccontextmanager
from datetime import datetime, timezone
from fastapi import Depends, FastAPI, HTTPException, WebSocket, WebSocketDisconnect
from pydantic import BaseModel, EmailStr, Field
from sqlalchemy import text
from sqlalchemy.orm import Session
from .db import Base, engine, get_db
from .dependencies import ApiPrincipal, current_account, current_device, require_scope
from .models import Account, ApiKey, AuditEvent, Command, Device, PermissionSnapshot
from .security import create_access_token, digest, hash_password, new_token, verify_password

ALLOWED = {"refresh_status", "sync_permissions", "notify", "request_support", "revoke"}
SCOPES = ["device.read", "device.status.read", "permissions.read", "capabilities.read", "commands.request"]
sockets: dict[str, set[WebSocket]] = {}

class RegisterRequest(BaseModel):
    email: EmailStr
    password: str = Field(min_length=12, max_length=128)
class LoginRequest(BaseModel):
    email: EmailStr
    password: str
class EnrollRequest(BaseModel):
    display_name: str = "My device"
    manufacturer: str = "Unknown"
    model: str = "Unknown"
    android_version: str = "Unknown"
class HeartbeatRequest(BaseModel):
    battery_percent: int | None = None
    charging: bool | None = None
    network_type: str = "unknown"
class PermissionItem(BaseModel):
    key: str
    state: str
class PermissionSyncRequest(BaseModel):
    items: list[PermissionItem]
class CommandRequest(BaseModel):
    type: str
    detail: str = ""

@asynccontextmanager
async def lifespan(app: FastAPI):
    Base.metadata.create_all(bind=engine)
    yield

app = FastAPI(title="MOB CORE API", version="1.0.0", docs_url=None, redoc_url=None, openapi_url=None, lifespan=lifespan)

def audit(db, actor_type, actor_id, event_type, device_id=None, detail=""):
    db.add(AuditEvent(actor_type=actor_type, actor_id=actor_id, device_id=device_id, event_type=event_type, detail=detail[:1000]))

async def broadcast(device_id: str, payload: dict):
    for socket in list(sockets.get(device_id, set())):
        try:
            await socket.send_json(payload)
        except Exception:
            sockets.get(device_id, set()).discard(socket)

@app.get("/health/live")
def health_live():
    return {"status": "alive", "service": "mob-core-api"}

@app.get("/health/ready")
def health_ready(db: Session = Depends(get_db)):
    try:
        db.execute(text("SELECT 1"))
    except Exception as exc:
        raise HTTPException(status_code=503, detail="Database unavailable") from exc
    return {"status": "ready", "database": "ok"}

@app.post("/v1/auth/register", status_code=201)
def register(payload: RegisterRequest, db: Session = Depends(get_db)):
    email = payload.email.lower()
    if db.query(Account).filter(Account.email == email).first():
        raise HTTPException(status_code=409, detail="Account already exists")
    account = Account(email=email, password_hash=hash_password(payload.password))
    db.add(account); db.commit(); db.refresh(account)
    token, expires = create_access_token(account.id)
    audit(db, "account", account.id, "account.registered"); db.commit()
    return {"access_token": token, "expires_in": expires, "account_id": account.id}

@app.post("/v1/auth/login")
def login(payload: LoginRequest, db: Session = Depends(get_db)):
    account = db.query(Account).filter(Account.email == payload.email.lower(), Account.status == "active").first()
    if account is None or not verify_password(payload.password, account.password_hash):
        raise HTTPException(status_code=401, detail="Invalid email or password")
    token, expires = create_access_token(account.id)
    return {"access_token": token, "expires_in": expires, "account_id": account.id}

@app.post("/v1/devices/enroll", status_code=201)
def enroll(payload: EnrollRequest, account: Account = Depends(current_account), db: Session = Depends(get_db)):
    secret, api = new_token("mc_dev_"), new_token("mc_live_")
    device = Device(owner_id=account.id, display_name=payload.display_name[:80], manufacturer=payload.manufacturer[:80], model=payload.model[:120], android_version=payload.android_version[:40], device_secret_hash=digest(secret), is_online=True, last_seen_at=datetime.now(timezone.utc))
    db.add(device); db.flush()
    db.add(ApiKey(device_id=device.id, token_hash=digest(api), token_prefix=api[:12], scopes=SCOPES))
    audit(db, "account", account.id, "device.enrolled", device.id); db.commit()
    return {"device_id": device.id, "device_credential": secret, "api_key": api, "scopes": SCOPES}

@app.post("/v1/devices/heartbeat")
def heartbeat(payload: HeartbeatRequest, device: Device = Depends(current_device), db: Session = Depends(get_db)):
    device.battery_percent = payload.battery_percent
    device.charging = payload.charging
    device.network_type = payload.network_type[:24]
    device.is_online = True
    device.last_seen_at = datetime.now(timezone.utc)
    db.commit()
    return {"ok": True, "device": pack(device)}

@app.put("/v1/devices/permissions")
def sync_permissions(payload: PermissionSyncRequest, device: Device = Depends(current_device), db: Session = Depends(get_db)):
    for item in payload.items:
        row = db.query(PermissionSnapshot).filter(PermissionSnapshot.device_id == device.id, PermissionSnapshot.permission_key == item.key).first()
        if row is None:
            db.add(PermissionSnapshot(device_id=device.id, permission_key=item.key[:80], state=item.state[:24]))
        else:
            row.state = item.state[:24]
    db.commit()
    return {"synced": len(payload.items)}

@app.get("/v1/devices/commands")
def pending_commands(device: Device = Depends(current_device), db: Session = Depends(get_db)):
    rows = db.query(Command).filter(Command.device_id == device.id, Command.status == "pending").all()
    return {"commands": [{"id": row.id, "type": row.type, "requires_approval": row.requires_approval} for row in rows]}

@app.post("/v1/commands/{command_id}/result")
def command_result(command_id: str, payload: CommandRequest, device: Device = Depends(current_device), db: Session = Depends(get_db)):
    command = db.get(Command, command_id)
    if command is None or command.device_id != device.id:
        raise HTTPException(status_code=404, detail="Command not found")
    command.status = "approved" if payload.type == "approved" else "rejected"
    command.result = payload.detail[:1000]
    db.commit()
    return {"ok": True, "status": command.status}

@app.get("/v1/device/status")
def device_status(principal: ApiPrincipal = Depends(require_scope("device.status.read"))):
    return pack(principal.device)

@app.post("/v1/commands")
async def create_command(payload: CommandRequest, principal: ApiPrincipal = Depends(require_scope("commands.request")), db: Session = Depends(get_db)):
    if payload.type not in ALLOWED:
        raise HTTPException(status_code=422, detail="Command is not allowed")
    command = Command(device_id=principal.device.id, type=payload.type, requires_approval=True)
    db.add(command); db.commit()
    await broadcast(principal.device.id, {"event": "command", "id": command.id, "type": command.type})
    return {"id": command.id, "status": command.status}

@app.websocket("/v1/realtime")
async def realtime(websocket: WebSocket, db: Session = Depends(get_db)):
    device = db.query(Device).filter(Device.device_secret_hash == digest(websocket.query_params.get("device") or ""), Device.status == "active").first()
    if device is None:
        await websocket.close(code=4401)
        return
    await websocket.accept()
    sockets.setdefault(device.id, set()).add(websocket)
    try:
        await websocket.send_json({"event": "connected", "device_id": device.id})
        while True:
            await websocket.receive_text()
    except WebSocketDisconnect:
        sockets.get(device.id, set()).discard(websocket)

def pack(device: Device) -> dict:
    return {"device_id": device.id, "name": device.display_name, "model": device.model, "android_version": device.android_version, "battery": device.battery_percent, "network": device.network_type, "online": device.is_online, "status": device.status}
