# Privacy Policy for VRCM

**Last Updated:** December 9, 2026

## 1. Overview

VRCM is an open-source, third-party companion application for VRChat. VRCM is an unofficial app: it is not affiliated with, endorsed by, or sponsored by VRChat Inc. VRChat is a trademark of VRChat Inc.

VRCM's developers do not operate their own server for collecting user data, and VRCM contains no advertising. The Android and iOS versions use Google Firebase to collect anonymous usage statistics and crash reports, as described in section 6. The desktop version does not send usage statistics or crash reports.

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
- **Google Firebase (Android and iOS only):** usage statistics through Firebase Analytics and crash reports through Firebase Crashlytics, as described in section 6.

When you explicitly upload a gallery image or avatar cover, the selected image is processed on your device and then sent to VRChat. VRCM does not proxy these requests through a VRCM-operated server.

## 4. Clipboard and external links

When VRCM returns to the foreground, it may inspect clipboard text locally for an exact supported VRChat URL or content ID. Unrelated clipboard text is ignored. VRCM asks for confirmation before resolving a clipboard target through the VRChat API.

On supported platforms, a `vrchat.com` link opened from another app can also be handed directly to VRCM. VRCM validates supported official URL formats before requesting the target content.

## 5. Notifications and background monitoring

On Android, optional background friend monitoring communicates with VRChat while the foreground service is active. VRCM can create local system notifications for selected friend activity, requests, group events, Boop events, and VRChat service status. Notification preferences and observed activity remain in local app storage.

Background monitoring is opt-in and can be disabled from VRCM's notification settings. Android notification permission and battery-management behavior are controlled by the operating system.

## 6. Usage statistics, crash reports, and advertising

The Android and iOS versions of VRCM use two Google Firebase services. Builds that are compiled without VRCM's Firebase configuration, such as builds made from a fork of the source code, send nothing to Firebase. The desktop version does not include Firebase.

**Usage statistics (Firebase Analytics)** help the developers understand which features are used. They include:

- which VRCM screens you open, identified only by the screen type, such as "user profile" or "world profile", and never by the user, world, group, or other content shown on it;
- events that Firebase records automatically, such as the first time the app is opened, session starts, time spent in the app, app and operating-system updates, and, on Android, app removal or clearing app data;
- device and app information, such as device model and brand, operating-system version, app version, language, screen resolution, and the store the app was installed from;
- an approximate location (country, region, and city) that Google derives from your IP address;
- a random app-instance identifier that Firebase creates when the app is installed and that changes if you reinstall the app or clear its data. On iOS, Firebase may also use the identifier for vendor (IDFV) that iOS provides to apps from the same developer.

You can turn off usage statistics at any time in **Settings → Privacy & Data → Send usage statistics**. When it is off, Firebase Analytics stops collecting and sending these events.

**Crash reports (Firebase Crashlytics)** help the developers find and fix crashes. When VRCM crashes or records an unexpected error, the report includes the error type, message, and stack trace; the time it happened; device model, operating-system version, orientation, free memory and storage, and whether the device is rooted or jailbroken; the VRCM screen that was open; and a random installation identifier. If usage statistics are on, the report also includes the most recent usage-statistics events. Crash reports are sent even when usage statistics are off, because they are the main way the developers learn about crashes.

Usage statistics and crash reports do not include your VRChat account identifier, user name, friends, messages, login credentials, or the content you view. VRCM does not set a user identifier in Firebase, does not collect the Android advertising ID or the iOS advertising identifier (IDFA), and does not track you across other companies' apps or websites.

Google processes this data as a service provider for the VRCM developers under the [Firebase terms and privacy information](https://firebase.google.com/support/privacy). Data is stored on Google's servers, which may be outside your country.

VRCM contains no advertising and does not sell personal information. The VRCM developers do not receive the local social statistics described in section 2.

Third-party services contacted by the app process requests under their own policies. Information may also leave VRCM when you deliberately use the system share sheet, save an export to shared storage, or open a link in another application.

## 7. Your controls

You can turn off usage statistics in **Settings → Privacy & Data → Send usage statistics**, disable Android background monitoring and individual notification categories, clear VRCM's cache, remove exported images from system storage, or uninstall the app to remove its private local data. Signing out removes the active authenticated session; platform backups may remain subject to your operating-system backup settings.

## 8. Children's privacy

VRCM does not knowingly collect personal information from children. The anonymous usage statistics and crash reports described in section 6 are not linked to a VRChat account or any other personal identity. Use of VRChat remains subject to VRChat's age requirements and policies.

## 9. Changes to this policy

If VRCM's data practices change, this policy will be updated with a new revision date.

## 10. Contact

For privacy questions, contact **kamosama.dev@gmail.com**.
