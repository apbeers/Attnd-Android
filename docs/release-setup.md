---
kind: reference
summary: How to sign and upload the app to Google Play by hand.
read-when: releasing by hand or changing signing
owns:
---

# Android Release Pipeline — Setup Guide

The workflow at `.github/workflows/android.yml` (see `docs/ci-and-store.md`)
builds a signed AAB and uploads it to Google Play: every push to `develop` → internal testing; `main`, run by hand
only → production.
Add the secrets below in **GitHub → Settings → Secrets and variables → Actions**
before the first run.

---

## Secrets required

### Upload key (signing)

**Upload key reset: done (2026-12-13).** The old upload key's values were once written here (the repository is
public), so the owner reset the upload key in Play Console (App integrity → Upload key reset). The new key is a PKCS12
keystore with a strong password, valid in Play since Dec 12, 2026 at 8:39 PM Central (certificate SHA-1
`F3:FE:97:94:AA:5D:F8:53:42:D0:2D:68:D4:35:95:53:0F:7E:C5:C5`, SHA-256
`4C:B3:03:A4:7B:B3:8B:A0:BE:F6:3F:C1:31:D5:96:D2:92:D6:2E:67:8A:42:D2:84:F2:01:E3:34:8C:1A:C0:FF`, RSA 4096,
valid until 2054). The four secrets below hold it, `upload_certificate.pem` is its certificate (public), and Android
run 69 (version code 69000) was signed with it and accepted by Play internal testing. The old keystore is deleted.
Never write a keystore path, alias or password into this repo again (docs, scripts or commit messages).

Where the values live:
- **CI**: the GitHub Actions secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and
  `ANDROID_KEY_PASSWORD` (the `dev` and `production` environments read them; `android.yml` writes a temporary
  `signing.properties` and deletes it after the build).
- **Locally**: `signing.properties` at the repo root (`STORE_FILE`, `STORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`;
  git-ignored), and the keystore file on the owner's Mac; its password is in the owner's macOS Keychain and password
  manager. **Ask the owner** for them; attnd-web `SETUP.md` (Key reference → `ANDROID_KEYSTORE_BASE64`) says where
  each lives. None of it goes into this repo.

### 1. `ANDROID_KEYSTORE_BASE64`
The upload keystore file (`.jks`) as a base64 string:
```bash
base64 -i <path to the .jks> | pbcopy
```
Paste the clipboard value as the secret.

> **Keep the original .jks file safe**, with a backup in a password manager or encrypted storage. With Play App
> Signing a lost or leaked upload key can be reset in Play Console; without it the app could never be updated.

---

### 2. `ANDROID_KEYSTORE_PASSWORD`
The keystore's password. Ask the owner.

---

### 3. `ANDROID_KEY_ALIAS`
The alias of the key inside the keystore. Ask the owner.

---

### 4. `ANDROID_KEY_PASSWORD`
The key's own password (may be the same as the keystore password). Ask the owner.

---

### 5. `GOOGLE_PLAY_SERVICE_ACCOUNT_JSON`
A Google Cloud service account JSON key that has permission to publish to
Google Play. This is the most involved step.

**How to create it:**

1. Open [Google Play Console](https://play.google.com/console) → your app →
   **Setup → API access**.
2. Click **Link to a Google Cloud project** (create one if needed).
3. In Google Cloud Console → **IAM & Admin → Service Accounts** → **Create
   service account**.
   - Name it something like `github-release`.
   - Click **Create and continue**.
4. Grant it the role **Service Account User** at the project level, then close.
5. Back in Google Play Console → **Setup → API access** → **Grant access** next
   to the new service account.
   - Set permissions to **Release manager** (or at minimum: "Manage production
     releases" and "Manage testing track releases").
   - Click **Invite user**.
6. In Google Cloud Console → the service account → **Keys → Add key → Create
   new key → JSON**.
7. Download the `.json` file.
8. Add the **entire contents** of the JSON file as the secret value:
   ```bash
   cat service-account.json | pbcopy
   ```

---

### 6. `ATTND_API_KEY`
Already set from the CI test pipeline. No action needed.

---

## Choosing the release track

`scripts/ci/play_publish.py` picks the track by branch (`develop` → internal testing, `main` → production, staged when
`PLAY_ROLLOUT` < 1); see `docs/ci-and-store.md`.

---

## App signing by Google Play (optional)

Google Play offers to re-sign your app with their own key (Play App Signing).
If you opt in, Google stores the final signing key and your upload key (the
keystore above) is only used to verify the upload. This is recommended for new
apps — enable it in Play Console → **Setup → App signing** before the first
release.

---

## What the pipeline produces

`app/build/outputs/bundle/release/app-release.aab` — a signed Android App
Bundle uploaded directly to the internal track. No APK is produced (the Play
Store generates optimized APKs from the AAB for each device).
