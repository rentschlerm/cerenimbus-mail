# Cerenimbus Mail

Android app for the company webmail (cerenimbus.com/webmail, cPanel).

- **Webmail in an app** — opens the webmail and stays signed in (optional auto sign-in with your saved login)
- **New-mail notifications** — checks the inbox over IMAP every 15 minutes, or instantly (IMAP IDLE)
- **Google Calendar** — meeting invites (.ics) open straight in the calendar editor; every mail notification has an *Add to Calendar* button; the 📅 button opens Google Calendar

## Install on your phone
Open the latest release on your phone and download **CerenimbusMail.apk**:
https://github.com/rentschlerm/cerenimbus-mail/releases/latest

## First-time setup
1. Open the app and tap **Set up** (or ⚙).
2. Enter your company email and password, choose a notification mode, tap **Save & test connection**.
3. Tap **Let it run in the background** and choose Allow (needed on Xiaomi/Oppo/Vivo/Realme phones).

The IMAP server defaults to `mail.cerenimbus.com`, port 993. If the test fails with a certificate error, enter the server hostname shown in cPanel → Email Accounts → Connect Devices, or tick *Allow certificate mismatch*.

## Changing the app
Edit the Java files under `app/src/main/java/` and push to `main`. GitHub Actions builds a new APK and publishes it as a release. `app/cerenimbusmail.keystore` is the signing key that lets updates install over the old version — keep it in the repo.
