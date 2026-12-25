import hashlib, secrets
from datetime import datetime, timedelta, timezone
import jwt
from argon2 import PasswordHasher
from argon2.exceptions import VerifyMismatchError, VerificationError
from fastapi import HTTPException

_hasher = PasswordHasher(time_cost=2, memory_cost=32768, parallelism=2)

def hash_password(password: str) -> str:
    return _hasher.hash(password)

def verify_password(password: str, password_hash: str) -> bool:
    try:
        return _hasher.verify(password_hash, password)
    except (VerifyMismatchError, VerificationError):
        return False

def digest(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()

def new_token(prefix: str) -> str:
    return prefix + secrets.token_urlsafe(32)

def create_access_token(account_id: str) -> tuple[str, int]:
    from .config import get_settings
    settings = get_settings()
    expires = settings.access_token_minutes * 60
    now = datetime.now(timezone.utc)
    payload = {"sub": account_id, "iss": settings.jwt_issuer, "iat": now, "exp": now + timedelta(seconds=expires), "typ": "access"}
    return jwt.encode(payload, settings.jwt_secret, algorithm="HS256"), expires

def decode_access_token(token: str) -> str:
    from .config import get_settings
    settings = get_settings()
    try:
        payload = jwt.decode(token, settings.jwt_secret, algorithms=["HS256"], issuer=settings.jwt_issuer)
        if payload.get("typ") != "access" or not payload.get("sub"):
            raise ValueError("bad")
        return str(payload["sub"])
    except Exception as exc:
        raise HTTPException(status_code=401, detail="Invalid or expired access token") from exc
