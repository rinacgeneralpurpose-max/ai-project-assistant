# ai-project-assistant (R-assist)

Sales project tracking assistant combining:
- **Backend (Python / Flask + PostgreSQL + Google Sheets)**: read-only dashboard APIs (`/ui`), OIDC-authenticated controlled activity intake/review/apply/recovery (`/activity`), and strict fail-closed write guards.
- **Android App (`android/`, Kotlin / Jetpack Compose / Room)**: **R-assist v0.9.0** — local-first sales workflow tracker with 20 sequential sales tasks, 3-minute voice capture (**Android Speech** or optional 100% offline **Whisper via `sherpa-onnx` + Silero VAD**), on-device Hindi/English translation, IST reminders, Excel export (`.xlsx`), and JSON backup/restore.

## Local Development & Tests

### Backend & Dashboard JS Tests
```bash
pip install -r requirements.txt
node --test tests/*.test.cjs
python -m unittest discover -v -p "test_*.py"
```

### Android Build & Unit Tests
Requires JDK 17, Android SDK 35, and Gradle 8.9:
```bash
cd android
gradle :app:assembleDebug :app:testDebugUnitTest
```

## Key Environment Variables (Backend / Render)
| Variable | Purpose |
| --- | --- |
| `PROJECT_API_KEY` | API key for `/api/projects`, `/api/dashboard`, `/api/activities`, `/api/operations`, `/api/updates/*`, and `/verify-sheets`. |
| `GOOGLE_SHEET_ID` | Target spreadsheet ID for read-only verification and controlled writes. |
| `ACTIVITY_WORKFLOW_ENABLED` | Set to `true` to enable OIDC-authenticated `/api/activity/*` endpoints. |
| `ACTIVITY_GOOGLE_CLIENT_ID` | Public Google OAuth Web client ID for ID token verification. |
| `ACTIVITY_DATABASE_URL` | Dedicated PostgreSQL URL for activity submissions and immutable audit events. |
| `READONLY_DATABASE_URL` | Read-only PostgreSQL URL for `/api/operations`. |
| `ACTIVITY_*_SUBJECTS` | Comma-separated Google `sub` allowlists for `requester`, `reviewer`, `applier`, and `recovery`. |

## Documentation
- Backend / workflow docs: [`docs/`](docs/)
- Android prototype & pilot notes: [`android/README.md`](android/README.md)