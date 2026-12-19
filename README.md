# Game Time Player, Coach, and Organizer

## Download an Android app

Sign in to GitHub with an account invited to this private repository. Open **Releases**, select the latest test release, and expand **Assets**.

- **Players** download `GameTime-player-debug.apk` to view scores and send a profile to a coach.
- **Coaches** download `GameTime-coach-debug.apk` to manage team rosters and import player profiles.
- **Organizers** download `GameTime-organizer-debug.apk` to view tournament games and reports across divisions and categories.

You can install all three on the same phone. Open the downloaded APK and choose **Install** or **Update**. If Android reports a signature conflict, stop and ask the organizer for a matching build. Uninstalling may erase local data. The source ZIP is for developers.

In **Organizer**, sign in or set a password, then connect the same tournament report source from the menu. The Tournament Log opens across all divisions and categories; use its division selector or swipe left/right to switch divisions. Tap any game to view its score, rosters, and available game events. Player stats summarizes the selected scope. Tournament data is view-only.

## Share a profile

In **Player**, save your name under **Edit profile**. Open the menu and select **Send Profile to Coach**. Review your details, then choose **Send to Coach** or **Save Profile File**. The photo stays on your device.

In **Coach**, select the destination roster, open **Edit Roster**, and choose **Import Player Profile**. Review the player before confirming. Local roster changes do not update **Tournament Builder** automatically.

## Build

Use the Gradle wrapper with the Android SDK. On Windows run:

```cmd
.\gradlew.bat :app:assemblePlayerDebug :app:assembleCoachDebug :app:assembleOrganizerDebug
```

The local Organizer APK is `app/build/outputs/apk/organizer/debug/app-organizer-debug.apk`.

Keep the same signing key for updates. Debug APKs are for testing.
