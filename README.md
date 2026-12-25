# MOB CORE

User-authorized Android device API. No server UI. No hidden control.

- Android app: account, enrollment, API Center, live status, real permission status, user-approved commands.
- Server: FastAPI + PostgreSQL, API only. Docs UI is disabled.
- Sensitive actions never start without approval on the enrolled phone.
- Camera, microphone and screen are not silently activated.

## Server

```bash
cd server
pip install -r requirements.txt
DATABASE_URL=postgresql://... JWT_SECRET=long-random uvicorn app.main:app --host 0.0.0.0 --port 8000
```

Health: `GET /health/live`

## Android

Set the live API URL at build time:

```bash
cd android
./gradlew :app:assembleDebug -PMOB_CORE_API_URL=https://YOUR-RENDER-URL
```
