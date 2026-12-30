package com.dp.logcatapp.util

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The root grant command is plain text, so it can be checked on the JVM without a device.
 */
class RootPermissionTest {

  @Test
  fun `grant command grants the permission and the read_logs appop`() {
    val command = RootPermission.buildGrantCommand("com.dp.logcatapp")

    assertTrue(command.contains("pm grant com.dp.logcatapp android.permission.READ_LOGS"))
    assertTrue(command.contains("appops set com.dp.logcatapp READ_LOGS allow"))
  }

  @Test
  fun `read logs permission constant matches the manifest permission`() {
    assertTrue(RootPermission.READ_LOGS == "android.permission.READ_LOGS")
  }
}
