package io.github.vrcmteam.vrcm.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FriendActivityForegroundServiceTest {
    /** Koin 没有启动：如果被拒绝后仍继续初始化监测，解析依赖时就会抛异常。 */
    @Test
    fun stopsWithoutCrashingWhenSystemRejectsForegroundStart() {
        val controller = Robolectric.buildService(FriendActivityForegroundService::class.java)
        val service = controller.get()
        shadowOf(service).setThrowInStartForeground(
            ForegroundServiceStartNotAllowedException("mAllowStartForeground false"),
        )

        controller.create()

        assertTrue(shadowOf(service).isStoppedBySelf)
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(null, 0, 1))
        controller.destroy()
    }
}
