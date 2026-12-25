from fastapi import Depends, Header, HTTPException
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.orm import Session
from .db import get_db
from .models import Account, ApiKey, Device
from .security import decode_access_token, digest

_bearer = HTTPBearer(auto_error=False)

def current_account(credentials: HTTPAuthorizationCredentials | None = Depends(_bearer), db: Session = Depends(get_db)) -> Account:
    if credentials is None:
        raise HTTPException(status_code=401, detail="Login required")
    account = db.get(Account, decode_access_token(credentials.credentials))
    if account is None or account.status != "active":
        raise HTTPException(status_code=401, detail="Account is not active")
    return account

def current_device(x_device_credential: str | None = Header(default=None), db: Session = Depends(get_db)) -> Device:
    if not x_device_credential:
        raise HTTPException(status_code=401, detail="Device credential required")
    device = db.query(Device).filter(Device.device_secret_hash == digest(x_device_credential), Device.status == "active").first()
    if device is None:
        raise HTTPException(status_code=401, detail="Device is not enrolled")
    return device

class ApiPrincipal:
    def __init__(self, key: ApiKey, device: Device):
        self.key = key
        self.device = device

def require_scope(scope: str):
    def _checker(credentials: HTTPAuthorizationCredentials | None = Depends(_bearer), db: Session = Depends(get_db)) -> ApiPrincipal:
        if credentials is None:
            raise HTTPException(status_code=401, detail="API key required")
        key = db.query(ApiKey).filter(ApiKey.token_hash == digest(credentials.credentials), ApiKey.status == "active").first()
        if key is None or scope not in (key.scopes or []):
            raise HTTPException(status_code=403, detail=f"Missing scope: {scope}")
        if key.device.status != "active":
            raise HTTPException(status_code=403, detail="Device revoked")
        return ApiPrincipal(key, key.device)
    return _checker
