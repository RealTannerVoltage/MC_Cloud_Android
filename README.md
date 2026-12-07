# Minecloud_Mobile

Backup and restore Minecraft Bedrock Edition world save data to OneDrive, on-device.

Minecloud_Mobile is an Android app that reads the private save data of Minecraft Bedrock
(`com.mojang.minecraftpe`) through [Porter](https://porter.darken.eu/developers) — a
maintained Shizuku fork that hands apps an ADB/root-identity Binder — compresses each world
to a `tar.gz`, and stores it in a per-device folder in your OneDrive (`Apps/Minecloud_Mobile/<device>/`).
Restore pulls a backup back down and unpacks it into Minecraft's worlds directory with correct
ownership and SELinux context.

## Requirements

- Android 7.0+ (Porter SDK floor)
- [Porter](https://github.com/d4rken-org/porter) installed and its service started
- **Root identity in Porter.** ADB (shell uid 2000) cannot read other apps' private data, so
  backing up or restoring Minecraft worlds requires Porter to run with root (uid 0).
- A OneDrive account and an Azure app registration (below)

## One-time setup: Azure app registration

MSAL needs your own Azure application (this repo ships a placeholder config, so sign-in is
disabled until you complete this):

1. Go to [Azure Portal → App registrations](https://portal.azure.com/#blade/Microsoft_AAD_RegisteredApps/ApplicationsListBlade)
   → **New registration**.
2. Name it (e.g. `Minecloud_Mobile`), select **Personal Microsoft accounts and accounts in any
   organizational directory**, leave redirect URI empty for now, register.
3. Note the **Application (client) ID**.
4. Under **Authentication → Platform configurations**, add **Android**:
   - Package name: `com.tannervoltage.minecloud`
   - Signature hash: the base64url SHA-1 of your signing key:
     ```bash
     keytool -alias androiddebugkey -keystore ~/.android/debug.keystore -list -v \
       | grep SHA1 | cut -d ' ' -f4 | base64 -d | xxd -p -c 40
     ```
     …or use MSAL's documented `keytool` + `openssl` pipeline. If you have Python:
     `echo '<SHA1 hex>' | xxd -r -p | base64 | tr '+/' '-_' | tr -d '='`
5. Under **API permissions**, add delegated **Microsoft Graph → Files.ReadWrite.AppFolder**
   and **User.Read**, and grant consent.
6. Edit `app/src/main/res/raw/msal_config.json`:
   - `client_id`: your application (client) ID
   - `redirect_uri`: `msauth://com.tannervoltage.minecloud/<base64url SHA-1 signature hash>`

Backups land in OneDrive's app folder: `Apps/Minecloud_Mobile/`, so the app only needs the
narrow `Files.ReadWrite.AppFolder` scope.

## Building

```bash
./gradlew :app:assembleDebug
```

GitHub Actions builds a debug APK on every push (artifact: `Minecloud-debug-apk`).

## How it works

- **Porter connection** — the app collects `Porter.state`, asks for Porter's permission once,
  and reacts to Porter restarts, revocation, and version mismatches (see
  `porter/PorterManager.kt`).
- **Privileged shell** — world listing, `tar` packing, and unpack run through
  `connection.exec` / `connection.startProcess` at Porter's identity (`porter/ShellOps.kt`,
  `mc/WorldRepository.kt`). Restore re-applies the Minecraft app's uid/gid ownership and runs
  `restorecon` where available.
- **OneDrive** — MSAL public client auth, Microsoft Graph chunked upload sessions (5 MiB
  chunks) and streaming downloads (`onedrive/`).

## Privacy

Save data goes directly from your device to your own OneDrive. Nothing is sent anywhere else,
and no analytics are included.
