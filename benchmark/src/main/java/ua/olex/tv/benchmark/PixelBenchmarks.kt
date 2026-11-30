package ua.olex.tv.benchmark

import android.os.Build
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test

private const val TV="ua.olex.tv"
private const val LIBRARY="Library contents"
private fun requirePhone(){
    check(Build.MODEL=="Pixel 10 Pro" && Build.VERSION.SDK_INT==37){"Use a Pixel 10 Pro running Android 17."}
}
class ProfileGenerator {
    @get:Rule val profile=BaselineProfileRule()

    @Test fun libraryStartupAndScroll(){
        requirePhone()
        profile.collect(packageName=TV,includeInStartupProfile=true){
            pressHome()
            startActivityAndWait()
            val rows=checkNotNull(device.wait(Until.findObject(By.desc(LIBRARY).scrollable(true)),5000)){
                "Import enough local titles to make Home scroll before collecting this profile."
            }
            rows.setGestureMargin(device.displayWidth/10)
            rows.scroll(Direction.DOWN,.85f)
            device.waitForIdle()
            rows.scroll(Direction.UP,.85f)
            device.waitForIdle()
        }
    }
}
class StartupBenchmark {
    @get:Rule val benchmark=MacrobenchmarkRule()

    @Test fun coldStart(){
        requirePhone()
        benchmark.measureRepeated(
            packageName=TV,
            metrics=listOf(StartupTimingMetric()),
            compilationMode=CompilationMode.Partial(),
            startupMode=StartupMode.COLD,
            iterations=10,
            setupBlock={pressHome()},
        ){startActivityAndWait()}
    }
}
