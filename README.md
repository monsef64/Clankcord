# Discofi

**This repo is for the Android version. For the J2ME version, [go here](https://github.com/gtrxAC/Discofi).**

Discofi-Android is a new Discord client for legacy Android devices targeting versions under 5.0, currently in development. Its goal is to be an evolution of [Discord J2ME](https://github.com/gtrxAC/discord-j2me) and [Droidcord](https://github.com/leap0x7b/Droidcord) with a focus on proxyless connectivity, user-friendly UI, and maintainability.

> [!IMPORTANT]
> To avoid account restrictions, **use the "Direct" connection option and login with email and password whenever possible.** If you get a CAPTCHA when logging in, you may need to enable 2FA on your account and try the login again **while connected to a Wi-Fi network that you have previously used Discord on**.
> 
> Do **not** follow old Discord J2ME setup guides that ask you to get your token from browser dev tools.

### <div style="text-align: center;">[Download (Codeberg)](https://codeberg.org/gtrxAC/Discofi-Android/releases) - [Download (GitHub)](https://github.com/gtrxAC/Discofi-Android/releases/latest)</div>
### <div style="text-align: center;">[Support Server](https://discord.gg/2GKuJjQagp) <small>(go to #discord-j2me-wap)</small></div>

![](/img/screenshots.png)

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
* Native Holo UI on Android 3.0 or higher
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
