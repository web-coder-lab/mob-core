from collections.abc import Generator
from sqlalchemy import create_engine, event, text
from sqlalchemy.orm import DeclarativeBase, Session, sessionmaker
from .config import get_settings

engine = create_engine(get_settings().normalized_database_url, pool_pre_ping=True)

@event.listens_for(engine, "connect")
def _set_schema(dbapi_connection, _record):
    cursor = dbapi_connection.cursor()
    cursor.execute("CREATE SCHEMA IF NOT EXISTS mobcore")
    cursor.execute("SET search_path TO mobcore")
    cursor.close()

SessionLocal = sessionmaker(bind=engine, autoflush=False, autocommit=False)

class Base(DeclarativeBase):
    pass

def get_db() -> Generator[Session, None, None]:
    db = SessionLocal()
    try:
        yield db
    finally:
        db.close()
