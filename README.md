# Fic Library

A personal Android library for downloaded AO3 EPUB and HTML files. The app keeps imported books, folder pictures, favorites, bookmarks, and reading progress in private device storage. There is no account, cloud backup, or internet permission.

## Run in Android Studio

1. Open the repository root as an existing Android Studio project.
2. Use JDK 17 or 21 for Gradle and install Android SDK Platform 35 and Build Tools 35.0.0 when prompted.
3. Select the `app` run configuration and an Android 7.0 or newer device, then click **Run**. You can also build a debug APK with `./gradlew assembleDebug`.

The app's **Import fic** button opens Android's file picker. Choose your downloaded EPUB or HTML file. The reader lists separate chapters when the HTML download contains AO3 chapter markup, including for previously imported copies. A saved position from the old continuous view may need to be set again. The options beside each fic let you rename it in the library, choose a picture, favorite it, move it, or remove the library copy. Folder options let you rename a folder or choose its picture. Search matches folder names, fic titles, original filenames, and authors.

Use **New Fic** to save a card with any title, author, tags, and description you have. Tap the new card to enter a chapter title, story, and optional author notes. Use **Add Chapter** for more chapters, then tap **Save** to read the fic. Use **Edit story** in the three-dot menu to add or revise chapters later.

Open an imported fic to navigate its sections or save a named color bookmark. **Continue reading** opens the most recently read fic at its saved position. Keep your original downloads if you want to restore the books after uninstalling the app or clearing its data.

The downloadable APK is a debug build signed in the cloud. Your local Android Studio build normally uses its own debug key. An APK update must use the same key as the installed version. Use the same build and signing setup consistently if you want to keep the phone's library across updates.
