# WireVR — Building an APK via GitHub

This project includes a ready-to-use GitHub Actions workflow at `.github/workflows/build-apk.yml` that compiles the project into an installable `WireVR-debug.apk` in the cloud—no local Android Studio required.

## Option 1: From the Exported ZIP
1. Extract the downloaded ZIP file on your computer (so the `.github` folder and `app/` folder are visible).
2. Create a new repository on [GitHub](https://github.com/new).
3. Upload all extracted files (including the hidden `.github` folder) or push them with Git:
   ```bash
   git init
   git add .
   git commit -m "Initial WireVR commit"
   git branch -M main
   git remote add origin https://github.com/<YOUR_USERNAME>/<YOUR_REPO>.git
   git push -u origin main
   ```
4. Open the **Actions** tab on GitHub and click the **Build WireVR APK** workflow run.
5. Once finished, scroll down to **Artifacts** and download **WireVR-APK** (`WireVR-debug.apk`).

## Option 2: Direct Push from AI Studio
If you push directly to GitHub using the AI Studio GitHub integration, the **Build WireVR APK** workflow runs automatically on every push to `main`/`master`. You can also trigger it manually anytime from **Actions → Build WireVR APK → Run workflow**.
