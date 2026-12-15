package com.streamnext.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.streamnext.app.ui.components.isTelevisionDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Andromeda", appName)
  }

  @Test
  fun `manifest supports Android TV Leanback launcher and optional touchscreen`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val pm = context.packageManager

    val leanbackIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
    leanbackIntent.`package` = context.packageName
    val leanbackActivities = pm.queryIntentActivities(leanbackIntent, 0)
    assertTrue(
      "MainActivity must expose LEANBACK_LAUNCHER category for Android TV",
      leanbackActivities.any { it.activityInfo.name.endsWith("MainActivity") }
    )

    val appInfo = pm.getApplicationInfo(context.packageName, 0)
    assertNotEquals(0, appInfo.banner)

    val pkgInfo = pm.getPackageInfo(context.packageName, PackageManager.GET_CONFIGURATIONS)
    val features = pkgInfo.reqFeatures.orEmpty().associateBy { it.name }
    assertTrue(features.containsKey(PackageManager.FEATURE_LEANBACK))
    assertTrue(features.containsKey(PackageManager.FEATURE_TOUCHSCREEN))
    assertFalse(
      (features[PackageManager.FEATURE_TOUCHSCREEN]!!.flags and android.content.pm.FeatureInfo.FLAG_REQUIRED) != 0
    )
  }

  @Test
  @Config(qualifiers = "television")
  fun `isTelevisionDevice detects Android TV configuration`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    Shadows.shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
    assertEquals(
      Configuration.UI_MODE_TYPE_TELEVISION,
      context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
    )
    assertTrue(isTelevisionDevice(context))
  }
}
