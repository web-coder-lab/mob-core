# MOB CORE — deploy and build prompt

You are deploying and building MOB CORE. Do not redesign the product. Do not add a server UI. Do not add hidden surveillance, silent camera, silent microphone, or control of someone else's phone.

## What to do

1. Create a private GitHub repo named `mob-core`.
2. Push this complete source.
3. On Render, create a PostgreSQL database in the same region.
4. Create a Render Web Service from the `server` folder.
   - Runtime: Python
   - Build: `pip install -r requirements.txt`
   - Start: `uvicorn app.main:app --host 0.0.0.0 --port $PORT`
   - Health check: `/health/live`
   - Env:
     - `DATABASE_URL` = Render PostgreSQL internal URL
     - `JWT_SECRET` = long random secret
5. Verify:
   - `GET /health/live` returns alive
   - `GET /health/ready` returns database ok
   - `/docs` and `/openapi.json` must stay disabled
6. Build both debug APKs in GitHub Actions from the `android` folder.
   - Pass `-PMOB_CORE_API_URL=https://THE-LIVE-RENDER-URL`
   - Generate the Gradle wrapper if it is missing: `gradle wrapper`
   - Upload `app-debug.apk` as an artifact
7. Do not invent a dashboard. Do not expose secrets in the APK source. Do not enable silent device control.

## Product rules

- User enrolls their own device.
- API key is scoped to that device.
- Android permission is checked on the phone.
- Commands such as support requests require Approve or Reject on the device.
- Rejected or offline actions must not return fake success.

## Final report

Return:
- Render URL
- Health live: PASS/FAIL
- Health ready: PASS/FAIL
- APK artifact link
- Confirmation that server UI is absent
- Confirmation that silent camera/microphone/screen control is absent
