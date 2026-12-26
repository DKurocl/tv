package ua.olex.tv

import android.os.Looper
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
class SleepTimerTest {
    @Test fun onlyTheLatestTimerCanPauseAndEndIsConsumedOnce() {
        val scope=CoroutineScope(Dispatchers.Main.immediate+Job())
        var pauses=0
        val timer=SleepTimer(scope){pauses++}
        val main=shadowOf(Looper.getMainLooper())
        try {
            timer.set(SleepOption.Fifteen)
            timer.set(SleepOption.Thirty)
            main.idleFor(Duration.ofMinutes(15))
            assertEquals(0,pauses)
            assertFalse(timer.stopAtEnd())
            main.idleFor(Duration.ofMinutes(15))
            assertEquals(1,pauses)
            assertEquals(SleepOption.Off,timer.option)
            timer.set(SleepOption.Hour)
            timer.set(SleepOption.End)
            assertTrue(timer.stopAtEnd())
            assertFalse(timer.stopAtEnd())
            timer.set(SleepOption.Fifteen)
            timer.set(SleepOption.Off)
            main.idleFor(Duration.ofHours(1))
            assertEquals(1,pauses)
        } finally { scope.cancel() }
    }
}
