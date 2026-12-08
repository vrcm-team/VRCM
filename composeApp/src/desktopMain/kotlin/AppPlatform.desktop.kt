package io.github.vrcmteam.vrcm

class DesktopAppPlatform : AppPlatform {
    override val name: String  = System.getProperty("os.name")
    override val version: String  = System.getProperty("os.version")
    override val type: AppPlatformType  = AppPlatformType.Desktop
    // The build profiles startup with an empty local profile and no update requests.
    override val updateSource: AppUpdateSource? =
        AppUpdateSource.GitHub.takeUnless { java.lang.Boolean.getBoolean("vrcm.startupProfile") }
}
