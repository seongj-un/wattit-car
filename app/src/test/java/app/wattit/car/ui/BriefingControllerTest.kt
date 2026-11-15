package app.wattit.car.ui

import app.wattit.car.car.CarReading
import app.wattit.car.car.CarSource
import app.wattit.car.car.DriveWatcher
import app.wattit.car.car.ReadingProgress
import app.wattit.car.car.Speaker
import app.wattit.car.data.BriefingRequest
import app.wattit.car.data.HttpResult
import app.wattit.car.domain.BriefingState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class BriefingControllerTest {

    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    private class FakeCar(val reading: CarReading) : CarSource {
        override suspend fun read() = reading
        override fun release() = Unit
    }

    private class FakeSpeaker : Speaker {
        val read = mutableListOf<List<String>>()
        var stopped = 0
        var progress: ((ReadingProgress) -> Unit)? = null
        override fun speak(text: String) = Unit
        override fun speakSentences(sentences: List<String>, onProgress: (ReadingProgress) -> Unit) {
            read += sentences
            progress = onProgress
            onProgress(ReadingProgress.Reading(0))
        }
        override fun stop() {
            stopped++
        }
        override fun release() = Unit
    }

    private class FakeDrive(val works: Boolean) : DriveWatcher {
        var onDriving: (() -> Unit)? = null
        var stopped = false
        override suspend fun start(onDriving: () -> Unit): Boolean {
            this.onDriving = onDriving
            return works
        }
        override fun stop() {
            stopped = true
        }
    }

    private val monday = ZonedDateTime.parse("2026-11-16T18:00:00+09:00[Asia/Seoul]")
    private val ends = mutableListOf<BriefingEnd>()

    private fun controller(
        scope: kotlinx.coroutines.CoroutineScope,
        reading: CarReading = CarReading(32, 77400, null),
        answer: suspend (BriefingRequest) -> HttpResult = { HttpResult.Ok(res("briefing-mon-1800.json")) },
        speaker: FakeSpeaker = FakeSpeaker(),
        drive: FakeDrive = FakeDrive(works = true),
    ) = BriefingController(scope, FakeCar(reading), answer, speaker, drive, { reason, _ -> ends += reason }, { monday })

    @Test
    fun readyBriefingIsReadSentenceBySentence() = runTest {
        val requests = mutableListOf<BriefingRequest>()
        val speaker = FakeSpeaker()
        val c = controller(this, answer = { requests += it; HttpResult.Ok(res("briefing-mon-1800.json")) }, speaker = speaker)
        c.start()
        c.start()
        advanceUntilIdle()
        val state = c.ui.value.state as BriefingState.Ready
        assertEquals(3, state.sentences.size)
        assertEquals(listOf(state.sentences), speaker.read)
        assertEquals(BriefingRequest(32, 77400, 7.0, "self_low"), requests.single())
        assertTrue(c.ui.value.closesWhenDriving)
        speaker.progress!!(ReadingProgress.Reading(1))
        assertEquals(ReadingProgress.Reading(1), c.ui.value.reading)
    }

    @Test
    fun drivingClosesTenSecondsLaterWithoutStoppingTheVoice() = runTest {
        val speaker = FakeSpeaker()
        val drive = FakeDrive(works = true)
        val c = controller(this, speaker = speaker, drive = drive)
        c.start()
        advanceUntilIdle()
        drive.onDriving!!()
        drive.onDriving!!()
        advanceTimeBy(9_999)
        runCurrent()
        assertTrue(c.ui.value.state is BriefingState.Ready)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(BriefingState.Closed, c.ui.value.state)
        assertEquals(listOf(BriefingEnd.DRIVING), ends)
        assertEquals(0, speaker.stopped)
        assertTrue(drive.stopped)
    }

    @Test
    fun withoutTheGearThereIsNoAutoClosePromise() = runTest {
        val c = controller(this, drive = FakeDrive(works = false))
        c.start()
        advanceUntilIdle()
        assertFalse(c.ui.value.closesWhenDriving)
        assertTrue(c.ui.value.state is BriefingState.Ready)
    }

    @Test
    fun closeAndShowPlanStopTheVoice() = runTest {
        val speaker = FakeSpeaker()
        val c = controller(this, speaker = speaker)
        c.start()
        advanceUntilIdle()
        c.showPlan()
        c.close()
        assertEquals(listOf(BriefingEnd.SHOW_PLAN), ends)
        assertEquals(2, speaker.stopped)
    }

    @Test
    fun noCarValuesOrNoAnswerShowsNothing() = runTest {
        controller(this, reading = CarReading(null, 77400, null)).start()
        controller(this, reading = CarReading(32, null, null)).start()
        controller(this, answer = { HttpResult.Status(404, "{\"detail\":\"Not Found\"}") }).start()
        controller(this, answer = { HttpResult.Failed(java.io.IOException()) }).start()
        controller(this, answer = { HttpResult.Ok("{\"speech\": 1}") }).start()
        advanceUntilIdle()
        assertEquals(List(5) { BriefingEnd.NOTHING_TO_SHOW }, ends)
    }

    @Test
    fun aHangingServerIsGivenUpAfterTwentySeconds() = runTest {
        val never = CompletableDeferred<HttpResult>()
        val c = controller(this, answer = { never.await() })
        c.start()
        advanceTimeBy(19_999)
        runCurrent()
        assertEquals(BriefingState.Loading, c.ui.value.state)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(BriefingState.Closed, c.ui.value.state)
        assertEquals(listOf(BriefingEnd.NOTHING_TO_SHOW), ends)
    }

    @Test
    fun closingWhileLoadingIgnoresALateAnswer() = runTest {
        val late = CompletableDeferred<HttpResult>()
        val speaker = FakeSpeaker()
        val c = controller(this, answer = { late.await() }, speaker = speaker)
        c.start()
        runCurrent()
        c.close()
        late.complete(HttpResult.Ok(res("briefing-mon-1800.json")))
        advanceUntilIdle()
        assertEquals(BriefingState.Closed, c.ui.value.state)
        assertTrue(speaker.read.isEmpty())
        assertEquals(listOf(BriefingEnd.CLOSED), ends)
    }
}
