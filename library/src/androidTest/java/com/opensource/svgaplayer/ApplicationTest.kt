package com.opensource.svgaplayer

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ApplicationTest {

    @Test
    fun applicationContext_isApplicationInstance() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        assertTrue(appContext is Application)
    }
}
