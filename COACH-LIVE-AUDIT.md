# Game Time Referee / Coach live audit
Build the referee on the audit branch with :app:assembleDebug -PisolatedDeviceTest=true.
Install the separate Coach Audit APK on both coach phones. Use a trusted local Wi-Fi network.
Start a game, open Game Options > Cast / TV Scoreboard, then Start TV / Coach Viewers.
Share only the appropriate team link. Coach app menu > Live referee scoreboard > paste the link > Connect.
The public TV URL remains read-only. Each coach link has a different unpredictable 128-bit token and is bound to one team for the current game.
Coach clocks, scores, downs, possession, logos, blitzes and timeout counts update by polling. The coach's play clock remains visible independently of the TV preference.
Start the game clock before requesting a timeout. No request can stop the clock or deduct a timeout. The referee approves/declines on the main scoreboard; on approval the official engine records the timeout at the referee's approval time.
Duplicate request IDs are idempotent; each team can have one outstanding request; requests expire after 30 seconds or if no longer valid. Start/stop the viewer to revoke all links. Never share links with spectators. HTTP is unencrypted and is for trusted local testing only. No Dropbox access, player data, or other game actions are exposed through this protocol.
