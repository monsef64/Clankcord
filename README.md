# Clankcord

Clankcord is a Discord client for legacy Android devices targeting versions under 5.0, based on Discofi-Android by gtrxAC (which itself evolved from Discord J2ME and Droidcord). It focuses on proxyless connectivity, a user-friendly UI, and maintainability.

> [!IMPORTANT]
> To avoid account restrictions, **use the "Direct" connection option and login with email and password whenever possible.** If you get a CAPTCHA when logging in, you may need to enable 2FA on your account and try the login again **while connected to a Wi-Fi network that you have previously used Discord on**.
> 
> Do **not** follow old Discord J2ME setup guides that ask you to get your token from browser dev tools.

### <div style="text-align: center;">[Download latest release](https://github.com/monsef64/Clankcord/releases/latest)</div>
### <div style="text-align: center;">Signed CI builds are also available as workflow artifacts on every commit.</div>
## Screenshots

| Chat | Server channels |
|---|---|
| ![Chat screen with reactions and replies](/img/mockup_chat.png) | ![Channel list with unread badges](/img/mockup_channels.png) |
| **User profile** | **Main menu** |
| ![User profile dialog](/img/mockup_profile.png) | ![Main menu with servers, DMs and inbox](/img/mockup_main.png) |

## Status
### Working
* Password/token login
* QR login (with a proxy connection; direct QR login is not implemented yet)
* Multiple accounts
* Main menu with servers, DMs, and inbox
* Channel list with categories
* Chat screen with pagination, avatars, replies, timestamps
* Sending messages and replies
* Sending attachments (files up to 25 MB)
* Viewing attachments and embeds
* Text formatting with [nnmarkdown](https://github.com/shinovon/nnmarkdown)
* Emojis
* Message editing and deleting
* Jumping to replies
* Reactions (add, remove, and view who reacted; updated in real time)
* Pinned messages (pin, unpin, and view a channel's pins)
* Threads and forum/media channel posts (viewing and creating)
* User profiles (avatar, banner, bio, roles, join dates)
* Member lists on servers and group DMs
* Custom status
* Gateway
* Settings for theme, message count, etc.
* Modern native C UI rendered with the [Clay](https://github.com/nicbarker/clay) library over OpenGL ES 1.0 (default on Android 2.3+): main menu, channel list, chat with avatars, settings and user profiles
* Classic Android (Holo) UI still available by disabling "Native (Clay) UI"
* Unread indicator
* Ping indicator
* Notifications

### Planned for later
* Voice chat
* QR login without a gateway proxy (Discord's encrypted remote auth protocol)

### Not planned
* Friend requests (unsafe)
* Joining servers (unsafe)

## For developers
The build system used is Gradle 4.9 on Java 8. Android Studio can be used for development though using an older version such as 3.0.1 (171.4443003) is recommended.
