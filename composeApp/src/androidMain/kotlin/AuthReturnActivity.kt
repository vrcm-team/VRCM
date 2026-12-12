package io.github.vrcmteam.vrcm

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * 第三方登录的回跳入口。本机回调服务收到结果后把 Custom Tabs 重定向到 `<包名>://auth`，
 * Chrome 在前台启动这里，这里再用 CLEAR_TOP 把 MainActivity 带回前台，结束同一任务里位于它上层的网页。
 */
class AuthReturnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}
