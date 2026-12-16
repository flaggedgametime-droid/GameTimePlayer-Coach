# Game Time Player and Coach

## Download an Android app

Sign in to GitHub with an account invited to this private repository. Open Releases, select the latest test release and expand Assets.

- Players download GameTime-player-debug.apk to view scores and send a profile to a coach.
- Coaches download GameTime-coach-debug.apk to manage team rosters and import player profiles.

You can install both on the same phone. Open the downloaded APK and choose Install or Update. If Android reports a signature conflict, stop and ask the organizer for a matching build. Uninstalling may erase local data. The source ZIP is for developers.

## Share a profile

In Player, save your name under Edit profile. Open the menu and select Send Profile to Coach. Review your details, then choose Send to Coach or Save Profile File. The photo stays on your device.

In Coach, select the destination roster, open Edit Roster and choose Import Player Profile. Review the player before confirming. Local roster changes do not update Tournament Builder automatically.

## Build

Use the Gradle wrapper with the Android SDK. On Windows run:

    .\gradlew.bat :app:assemblePlayerDebug :app:assembleCoachDebug

Keep the same signing key for updates. Debug APKs are for testing.
