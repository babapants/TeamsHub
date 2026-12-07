# Teams Hub (Android)
Kotlin + Compose app using Microsoft Graph. Chats, teams, channels, team site files.

## Entra app registration
1. entra.microsoft.com > App registrations > New registration (Accounts in this org directory, or multitenant).
2. Authentication > Add a platform > Mobile and desktop > Custom redirect URI: `teamshub://auth`. Allow public client flows = Yes.
3. API permissions > Microsoft Graph > Delegated: User.Read, Chat.ReadWrite, Team.ReadBasic.All, Channel.ReadBasic.All, ChannelMessage.Read.All, ChannelMessage.Send, Files.Read.All, Sites.Read.All.
4. Grant admin consent (ChannelMessage.Read.All, Files.Read.All, Sites.Read.All need it).
5. Copy the Application (client) ID into the app at first launch.

## Build without Android Studio
Push this folder to GitHub. Actions > Build APK > download the `TeamsHub-debug-apk` artifact and sideload it.
