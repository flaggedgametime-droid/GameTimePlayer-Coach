# GameTimePlayer / Game Time Coach — partial development snapshot

Based on the supplied Tournament Scores Java Android project, retaining its native screens and bundled JavaScript report engine. Two Gradle product flavors have distinct application IDs. No changes to the original ZIP.

## Build on Windows
Open this directory in Android Studio with JDK 17 and Android SDK 36. From its terminal run `gradlew.bat assemblePlayerDebug assembleCoachDebug`. Expected outputs are `app/build/outputs/apk/player/debug/app-player-debug.apk` and `app/build/outputs/apk/coach/debug/app-coach-debug.apk`. These paths are expected, not verified builds. Linux/macOS: `bash gradlew assemblePlayerDebug assembleCoachDebug`.

## Implemented in source (not device tested)
Local editable profiles, generated UUID, player profile share via Android share sheet, tournament-specific division/category selection, filtered scores/standings/brackets/player totals, current-tournament personal stats matched by exact player ID. Existing tournament import, cached single tournament, report folder/Dropbox/shared viewer support retained. Dropbox token remains session-only. Coach flavor has a local coach profile and filtered viewer, not a functional roster inbox.

## Data contract
Existing tournament export unchanged: tournament.id, games, teams, fields, divisions, categories, builderResults. Categories reference divisionId; games reference divisionId and categoryId. Roster members use id; report event metadata references playerId. The generated UUID must be used as the roster member id by the organizer for personal stats to match. The new profile share envelope is separate from tournament JSON, with type gameTimePlayerProfile, version 1, id, name, number, division, category, team, league, primaryPosition, secondaryPosition. It is an unverified local export, not an authenticated request. No DOB or contact details exported.

## Missing / release blockers
No authenticated accounts, recovery, photo, DOB, guardian consent, coach request acceptance, roster builder, organizer approval, cross-device private sync, multi-tournament history, eligibility enforcement, or end-to-end integration. Do not deploy to youth users until these are implemented and tested. Viewer selection is a local display filter, not access control. Existing tournament feed may contain other divisions in its local cache. No APK produced: this environment has no Android SDK and cannot resolve Gradle download host. JavaScript syntax checked only; Java compilation and Android runtime unverified.
