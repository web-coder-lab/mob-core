from functools import lru_cache
from pydantic_settings import BaseSettings, SettingsConfigDict

class Settings(BaseSettings):
    database_url: str = "sqlite:///./mobcore_dev.db"
    jwt_secret: str = "CHANGE-ME-TO-A-RANDOM-32-BYTE-OR-LONGER-SECRET"
    jwt_issuer: str = "mob-core"
    access_token_minutes: int = 60
    model_config = SettingsConfigDict(env_file=".env", extra="ignore")

    @property
    def normalized_database_url(self) -> str:
        url = self.database_url
        if url.startswith("postgres://"):
            return url.replace("postgres://", "postgresql+psycopg://", 1)
        if url.startswith("postgresql://") and "+psycopg" not in url:
            return url.replace("postgresql://", "postgresql+psycopg://", 1)
        return url

@lru_cache
def get_settings() -> Settings:
    return Settings()
