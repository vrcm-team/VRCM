# Privacy Policy for VRCM

**Last Updated:** December 9, 2026

## 1. Overview

VRCM is an open-source, third-party companion application for VRChat. VRCM is an unofficial app: it is not affiliated with, endorsed by, or sponsored by VRChat Inc. VRChat is a trademark of VRChat Inc.

VRCM contains no advertising, and its developers do not operate their own server for collecting user data. To keep improving the app, the Android and iOS versions take part in a User Experience Improvement Program that gathers anonymous usage and stability information, as described in section 6.

VRCM must communicate with third-party services to provide its features. This policy explains what remains on your device and what is sent to those services.

## 2. Data stored on your device

Depending on the features you use, VRCM may store the following locally:

- account identifiers, settings, favorite groups, and authenticated VRChat session credentials;
- cached friend, user, world, group, avatar, notification, and gallery information;
- friend activity observed by VRCM, including presence changes, visited worlds, meetings, and time-together summaries;
- friend-network cache data;
- meetup-card configuration, selected local images, and downloaded profile decorations.

Authentication credentials use the platform's secure storage where available. Other application data is stored in VRCM's local app storage. Exported screenshots, gallery images, and meetup cards are written to a location you select or to the system photo gallery.

On iOS, VRCM only asks for permission to add photos to your library when you save an image; it cannot read your existing photos. Images you choose to upload are picked through the system photo picker, which shares only the images you select.

VRCM does not upload locally generated friend-activity statistics or friend-network data to a server operated by the VRCM developers.

## 3. Third-party network communication

VRCM sends requests directly to services needed for the action you request:

- **VRChat services:** authentication, profiles, friends, presence, worlds, instances, groups, notifications, avatars, inventory, and gallery operations, plus any report you choose to submit (the reported content, the category and reason you pick, and optional details) for review by VRChat's moderation team. Requests identify the app by its name, version, and project page, as VRChat requires. Information sent to VRChat is handled under VRChat's own privacy policy and terms.
- **GitHub:** builds distributed through GitHub Releases check the VRCM repository's latest public release. GitHub may receive standard network information such as your IP address and user-agent information.
- **Apple App Store:** builds installed from the App Store look up VRCM's current App Store version, sending the app's bundle identifier and your device's region, so VRCM can tell you when an update is available. Apple may receive standard network information such as your IP address and user-agent information. These builds do not contact GitHub; updates are installed through the App Store.
- **Google Play:** builds installed from Google Play ask the Google Play app on your device whether a newer version is available and open VRCM's Google Play page when you choose to update. These builds do not contact GitHub; updates are installed through Google Play.
- **Media hosts referenced by VRChat:** downloading profile images, world images, avatar images, and profile decorations for display or local caching.
- **Google Firebase (Android and iOS only):** the service provider for the User Experience Improvement Program described in section 6.

When you explicitly upload a gallery image or avatar cover, the selected image is processed on your device and then sent to VRChat. VRCM does not proxy these requests through a VRCM-operated server.

## 4. Clipboard and external links

When VRCM returns to the foreground, it may inspect clipboard text locally for an exact supported VRChat URL or content ID. Unrelated clipboard text is ignored. VRCM asks for confirmation before resolving a clipboard target through the VRChat API.

On supported platforms, a `vrchat.com` link opened from another app can also be handed directly to VRCM. VRCM validates supported official URL formats before requesting the target content.

## 5. Notifications and background monitoring

On Android, optional background friend monitoring communicates with VRChat while the foreground service is active. VRCM can create local system notifications for selected friend activity, requests, group events, Boop events, and VRChat service status. Notification preferences and observed activity remain in local app storage.

Background monitoring is opt-in and can be disabled from VRCM's notification settings. Android notification permission and battery-management behavior are controlled by the operating system.

## 6. User Experience Improvement Program

On Android and iOS, VRCM takes part in a User Experience Improvement Program. It helps the developers understand how the app is used, which features to improve next, and where problems such as crashes occur. The desktop version does not take part, and neither do builds made from VRCM's source code by others.

The program gathers anonymous information of the following kinds:

- **App usage:** which parts of VRCM are opened, how long the app is used, which main features are used (such as signing in and the sign-in method, sharing, favorites, and exporting or importing statistics), and how content was opened, such as from a shared link, a QR code, the clipboard, or a notification, including which VRCM feature created a shared link. Only the type of screen or content is recorded, never the user, world, group, or other content itself.
- **Stability:** when the app crashes or meets an unexpected error, technical details of the problem and the part of the app that was open at the time. When VRCM cannot read a response from VRChat, it reports which kind of request failed and a short description of the error, with identifiers and the response content removed.
- **Device and app information:** such as device model, operating-system version, app version, language, where the app was installed from (GitHub, Google Play, or the App Store), whether you are signed in, whether background monitoring is on, and an approximate region derived from the network connection.
- **Random identifiers:** created by the app or the operating system, used only to count devices and sessions. They are reset when the app is reinstalled or its data is cleared.

The program does not gather your VRChat account, user name, friends, messages, login credentials, or the content you view. It does not use advertising identifiers and does not track you across other companies' apps or websites.

The program is provided by Google Firebase (Firebase Analytics and Firebase Crashlytics), which processes the information on the developers' behalf under its [privacy and security terms](https://firebase.google.com/support/privacy). The information may be stored on servers outside your country.

You can leave the usage part of the program at any time in **Settings → Privacy & Data → Join the User Experience Improvement Program**. Crash and error reports continue to be sent so that problems can still be found and fixed.

VRCM contains no advertising and does not sell personal information. The VRCM developers do not receive the local social statistics described in section 2.

Third-party services contacted by the app process requests under their own policies. Information may also leave VRCM when you deliberately use the system share sheet, save an export to shared storage, or open a link in another application.

## 7. Your controls

You can leave the usage part of the User Experience Improvement Program in **Settings → Privacy & Data → Join the User Experience Improvement Program**, disable Android background monitoring and individual notification categories, clear VRCM's cache, remove exported images from system storage, or uninstall the app to remove its private local data. Signing out removes the active authenticated session; platform backups may remain subject to your operating-system backup settings.

## 8. Children's privacy

VRCM does not knowingly collect personal information from children. The anonymous information gathered by the User Experience Improvement Program in section 6 is not linked to a VRChat account or any other personal identity. Use of VRChat remains subject to VRChat's age requirements and policies.

## 9. Changes to this policy

If VRCM's data practices change, this policy will be updated with a new revision date.

## 10. Contact

For privacy questions, contact **kamosama.dev@gmail.com**.
