# SafeStore

A private, encrypted document vault for Android (Kotlin + Jetpack Compose, Material 3).

## Open in Android Studio
1. Android Studio → **File › New › Project from Version Control** → paste
   `https://github.com/nideeshkumarn-gif/SafeStore` (or open an existing copy and use **Git › Pull** to update).
2. Let Gradle sync. Let Gradle sync. It downloads the dependencies the first time, so you need internet.
3. Connect your phone (USB debugging on) → press **Run ▶**.

If Android Studio says the Gradle wrapper is missing, accept its offer to use the default Gradle, or run
`gradle wrapper` once in the project folder.

## Features
- **Master password** and optional **fingerprint/face unlock** (hardware Keystore key)
- **AES-256-GCM encryption** for every page, preview and detail; nothing is stored in plain form
- **Auto-lock** when you leave the app; screenshots and the recent-apps preview are blocked
- **10 ready-made folders**: IDs, Bills, Receipts & Warranty, Medical, Insurance, Bank, Property, Education, Vehicle, Travel
- **Custom folders** with your own name, icon and colour (edit or delete any time)
- **Multi-page documents**: scan with the camera or pick images/PDFs/any file (e.g. ID front + back)
- **Smart dates** with folder-aware labels: *Valid until* (IDs, insurance), *Due date* (bills), *Warranty ends* (receipts).
  Items expiring within 45 days appear under **Needs attention** on the home screen
- **Title suggestions** per folder (Aadhaar, PAN, Passport, RC Book, Lab Report…)
- **Quick access** (star a document), **search** across titles, notes and folders
- Built-in viewer: images (pinch to zoom), PDFs page by page, and *Open with…* for other files
- Share, move, edit, add pages, delete
- **Password manager**: logins, email, banking, app PINs and Wi-Fi in the same encrypted vault. Includes a password
  generator, a strength meter, *weak / reused* health checks, and copy that is marked sensitive and clears the
  clipboard after 45 s. Passwords show up in search and are part of the encrypted backup
- **Expiry reminders**: a daily check at 9 AM sends notifications 30, 7 and 1 day before, on the day and the day after.
  Notifications show only the folder and date, never the document title. You can turn them off in Settings
- **Share to SafeStore**: in WhatsApp, Gmail, Gallery or Files tap *Share → SafeStore*. Unlock and the file opens in
  the *New document* sheet, ready to save
- **Encrypted backup** to a `.zip` saved anywhere (Google Drive, pen drive). **Restore** merges into the current vault

- **Recovery key**: a 24-character key is shown once when the vault is created (or from Settings → Recovery key).
  On the lock screen, *Forgot password?* uses it to set a new master password. After a fingerprint unlock you can
  also set a new password without the old one
- **Rotate & crop** for photos before saving and for pages already saved
- Fluid motion: directional screen transitions, springy cards, animated lists

## Security notes
- The data key is wrapped by a PBKDF2-SHA256 key (120k iterations) derived from your password.
  Changing the password re-wraps the key without touching the documents.
- A backup opens only with the password that was in use when it was made.
- A forgotten password can be reset only with the recovery key (or a fingerprint unlock). Without either, the
  vault cannot be opened — not even by the app. The recovery key wraps the same data key (`recovery.json`).
- Android cloud backup is disabled (`allowBackup=false`). Use the app's own backup.

## Code map
```
crypto/Crypto.kt      AES-GCM, PBKDF2, biometric Keystore key
data/Vault.kt         storage, unlock, documents, folders, backup/restore
data/Models.kt        data classes, default folders, date logic, JSON
data/Media.kt         image decoding, PDF rendering
reminders/Reminders.kt daily WorkManager check + notifications
ui/*                  Compose screens (Lock, Home, Folder, Document, Settings, sheets)
```

## Credits
- Font: Inter by Rasmus Andersson, SIL Open Font License 1.1

## Build check
Every push runs `.github/workflows/build.yml`, which compiles a debug APK. Download it from the run's *Artifacts*.

## Ideas for next version
- Automatic edge detection for scanned pages
- Android Autofill service
