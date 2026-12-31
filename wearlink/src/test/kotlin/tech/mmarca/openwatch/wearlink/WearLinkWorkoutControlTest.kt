package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.Command
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.Control
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.Phase
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.State

class WearLinkWorkoutControlTest {

    @Test
    fun `a control and a state round-trip, a session with spaces and umlauts included`() {
        val start = Control(Command.START, "Fahrt am Würmufer 1", exerciseType = 8)
        val line = WearLinkWorkoutControl.formatControl(start)
        assertEquals(4, line.split(' ').size)
        assertEquals(start, WearLinkWorkoutControl.parseControl(line))
        assertEquals(Control(Command.STOP, "s"), WearLinkWorkoutControl.parseControl(WearLinkWorkoutControl.formatControl(Control(Command.STOP, "s"))))

        val state = State("Fahrt am Würmufer 1", Phase.STOPPED, 1_700_000_000_000L, WearLinkWorkoutControl.REASON_STOPPED_ON_DEVICE)
        assertEquals(state, WearLinkWorkoutControl.parseState(WearLinkWorkoutControl.formatState(state)))
        assertEquals(State(null, Phase.NONE, 0L), WearLinkWorkoutControl.parseState(WearLinkWorkoutControl.formatState(State(null, Phase.NONE, 0L))))
    }

    @Test
    fun `phone positions round-trip, a full line with the longest session fits the line limit`() {
        val fix = WearLinkWorkoutControl.PhoneFix(29_999, -89.999999, -179.999999, 99_999.9, -99_999.9, 99_999.99)
        val control = Control(Command.FIX, "s".repeat(WearLinkWorkoutControl.MAX_SESSION_LENGTH), fixes = List(WearLinkWorkoutControl.MAX_FIXES) { fix })
        val line = WearLinkWorkoutControl.formatControl(control)

        assertTrue(line.length < WearLinkProtocol.MAX_LINE_LENGTH)
        assertEquals(control.fixes.size, WearLinkWorkoutControl.parseControl(line)!!.fixes.size)
        val plain = Control(Command.FIX, "ride-1", fixes = listOf(WearLinkWorkoutControl.PhoneFix(1_000, 48.0, 10.0)))
        assertEquals(plain, WearLinkWorkoutControl.parseControl(WearLinkWorkoutControl.formatControl(plain)))
        assertFalse(plain.toString().contains("48.0"))
    }

    @Test
    fun `phone positions out of bounds are refused, and a watch without the capability is sent none`() {
        val head = "WO_CTL fix cmlkZS0x"
        assertNull(WearLinkWorkoutControl.parseControl(head))
        assertNull(WearLinkWorkoutControl.parseControl("$head 1000,91000000,0,-,-,-"))
        assertNull(WearLinkWorkoutControl.parseControl("$head 40000,48000000,10000000,-,-,-"))
        assertNull(WearLinkWorkoutControl.parseControl("$head 1000,48000000,10000000,-,-"))
        assertNull(WearLinkWorkoutControl.parseControl(head + " " + List(WearLinkWorkoutControl.MAX_FIXES + 1) { "1,0,0,-,-,-" }.joinToString(";")))
        assertFalse(WearLinkWorkoutControl.announced(Command.FIX, setOf(WearLinkWorkoutControl.CAPABILITY)))
        assertTrue(WearLinkWorkoutControl.announced(Command.FIX, setOf(WearLinkWorkoutControl.CAPABILITY_PHONE_GPS)))
    }

    @Test
    fun `a malformed control is refused`() {
        assertNull(WearLinkWorkoutControl.parseControl("WO_CTL start czE"))
        assertNull(WearLinkWorkoutControl.parseControl("WO_CTL jump czE"))
        assertNull(WearLinkWorkoutControl.parseControl("WO_CTL stop czE 8"))
        assertNull(WearLinkWorkoutControl.parseControl("WO_CTL stop !!"))
        assertNull(WearLinkWorkoutControl.parseControl(WearLinkWorkoutControl.formatControl(Control(Command.STOP, "x".repeat(129)))))
        assertNull(WearLinkWorkoutControl.parseState("WS - flying 0 -"))
    }

    @Test
    fun `a control reaches the watch's handler and its state comes back, an old watch answers unsupported`() {
        val token = WearLinkToken.generate()
        val loopback = Loopback().also { it.trust.tokens[it.phoneAddress] = token }
        val link = loopback.connect()
        val session = (WearLinkClient.hello(link.clientConnection, WearLinkProtocol.Hello(WearLinkProtocol.VERSION, setOf("hr"), token, "Pixel")) as WearLinkOutcome.Ok).value

        val answer = session.workoutControl(Control(Command.START, "ride-1", exerciseType = 8))

        assertEquals(WearLinkOutcome.Ok(State("ride-1", Phase.FAILED, 0L, WearLinkWorkoutControl.REASON_UNSUPPORTED)), answer)
        session.close()
    }

    @Test
    fun `a stopped workout's summary rides on its state, every part optional`() {
        val full = WearLinkWorkoutControl.State(
            "ride-1", WearLinkWorkoutControl.Phase.STOPPED, 9_000L, "stopped_on_device",
            WearLinkWorkoutControl.Summary(listOf(60, 600, 1200, 300, 0), listOf(98, 118, 137, 157, 177), 61.234, 24, 41),
        )
        assertEquals(full, WearLinkWorkoutControl.parseState(WearLinkWorkoutControl.formatState(full)))
        val bare = full.copy(summary = WearLinkWorkoutControl.Summary())
        assertEquals(bare, WearLinkWorkoutControl.parseState(WearLinkWorkoutControl.formatState(bare)))
        assertEquals(null, WearLinkWorkoutControl.parseState("WS cmlkZS0x stopped 9000 - 1,x - - - -"))
    }

    @Test
    fun `a watch carries the phase the phone knows, and needs it`() {
        val watch = WearLinkWorkoutControl.Control(WearLinkWorkoutControl.Command.WATCH, "ride-1", known = WearLinkWorkoutControl.Phase.PAUSED)
        assertEquals(watch, WearLinkWorkoutControl.parseControl(WearLinkWorkoutControl.formatControl(watch)))
        assertEquals(null, WearLinkWorkoutControl.parseControl("WO_CTL watch cmlkZS0x"))
    }

    @org.junit.Test
    fun `a start carries a goal and an older line without one still reads`() {
        val control = WearLinkWorkoutControl.Control(WearLinkWorkoutControl.Command.START, "s1", 56, goal = "pace:10000:3300")
        val line = WearLinkWorkoutControl.formatControl(control)
        org.junit.Assert.assertEquals(control, WearLinkWorkoutControl.parseControl(line))
        val plain = WearLinkWorkoutControl.Control(WearLinkWorkoutControl.Command.START, "s1", 56)
        org.junit.Assert.assertEquals(plain, WearLinkWorkoutControl.parseControl(WearLinkWorkoutControl.formatControl(plain)))
        org.junit.Assert.assertNull(WearLinkWorkoutControl.parseControl("$line BAD GOAL!"))
    }

    @org.junit.Test
    fun `a start carries a plan, and only a plan is one that needs the capability`() {
        val plan = "plan:d2000:d3000p240-299:d2000"
        val control = WearLinkWorkoutControl.Control(WearLinkWorkoutControl.Command.START, "s1", 56, goal = plan)
        org.junit.Assert.assertEquals(control, WearLinkWorkoutControl.parseControl(WearLinkWorkoutControl.formatControl(control)))
        org.junit.Assert.assertTrue(WearLinkWorkoutControl.isStepsGoal(plan))
        org.junit.Assert.assertFalse(WearLinkWorkoutControl.isStepsGoal("interval:60:60:8"))
    }

    private val live = WearLinkWorkoutControl.Live(
        "ride-1", 3_725, heartRateBpm = 152, zone = 3, distanceMetres = 18_400, speedDecimetresPerSecond = 61,
        altitudeMetres = -12, stepIndex = 2, stepRemaining = 340, lapCount = 4,
    )

    @Test
    fun `live and lap are commands, and a live line round trips with its missing parts`() {
        for (command in listOf(Command.LIVE, Command.LAP)) {
            val control = Control(command, "Fahrt 1")
            assertEquals(control, WearLinkWorkoutControl.parseControl(WearLinkWorkoutControl.formatControl(control)))
        }
        assertEquals("WO_CTL live cmlkZS0x", WearLinkWorkoutControl.formatControl(Control(Command.LIVE, "ride-1")))
        assertNull(WearLinkWorkoutControl.parseControl("WO_CTL lap czE 8"))
        assertNull(WearLinkWorkoutControl.parseControl("WO_CTL LIVE czE"))
        assertEquals(live, WearLinkWorkoutControl.parseLive(WearLinkWorkoutControl.formatLive(live)))
        val bare = WearLinkWorkoutControl.Live("ride-1", 0)
        assertEquals("WL cmlkZS0x 0 - - - - - - - -", WearLinkWorkoutControl.formatLive(bare))
        assertEquals(bare, WearLinkWorkoutControl.parseLive(WearLinkWorkoutControl.formatLive(bare)))
    }

    @Test
    fun `a live value out of its bound is left out, not sent`() {
        val wild = live.copy(heartRateBpm = 900, zone = 0, distanceMetres = -1, speedDecimetresPerSecond = 5_000, altitudeMetres = 99_999)
        val back = WearLinkWorkoutControl.parseLive(WearLinkWorkoutControl.formatLive(wild))
        assertEquals(live.copy(heartRateBpm = null, zone = null, distanceMetres = null, speedDecimetresPerSecond = null, altitudeMetres = null), back)
    }

    @Test
    fun `malformed live lines are refused`() {
        val good = WearLinkWorkoutControl.formatLive(live)
        val fields = good.split(' ')
        val bad = mutableListOf(
            "", "WL", "WS cmlkZS0x 5 - - - - - - - -", "$good extra", good.substringBeforeLast(' '), good.replace(" ", "  "),
            "WL !! 5 - - - - - - - -", "WL cmlkZS0x -5 - - - - - - - -", "WL cmlkZS0x 99999999 - - - - - - - -",
            "WL cmlkZS0x 5 x - - - - - - -", "WL cmlkZS0x 5 +1 - - - - - - -", "WL cmlkZS0x 5 007 - - - - - - -",
            "WL cmlkZS0x 5 1.5 - - - - - - -", "WL cmlkZS0x 5 301 - - - - - - -", "WL cmlkZS0x 5 - 10 - - - - - -",
            "WL cmlkZS0x 5 - - 99999999999999 - - - - -", "WL cmlkZS0x 5 - - - - - - - 10000", "WL cmlkZS0x 5 - - - - - - - --",
            "WL cmlkZS0x 5 - - - - - - - \u0000", "WL " + "x".repeat(300) + " 5 - - - - - - - -",
        )
        for (index in 2 until fields.size) bad += fields.toMutableList().also { it[index] = "z" }.joinToString(" ")
        for (line in bad) assertNull(line, WearLinkWorkoutControl.parseLive(line))
        // Fuzz: random cuts and swaps of a good line never throw and never produce a value out of its bound.
        val random = java.util.Random(7)
        repeat(2_000) {
            val chars = good.toCharArray()
            repeat(1 + random.nextInt(3)) { chars[random.nextInt(chars.size)] = " -0129Zz+".random(kotlin.random.Random(random.nextLong())) }
            val line = String(chars).let { if (random.nextBoolean()) it.take(random.nextInt(it.length + 1)) else it }
            WearLinkWorkoutControl.parseLive(line)?.let { value ->
                assertEquals(value, WearLinkWorkoutControl.parseLive(WearLinkWorkoutControl.formatLive(value)))
            }
            WearLinkWorkoutControl.parseAnswer(line)
        }
    }

    @Test
    fun `the answer to live is a figures line or a state line`() {
        val figures = WearLinkWorkoutControl.LiveAnswer.Figures(live)
        assertEquals(figures, WearLinkWorkoutControl.parseAnswer(WearLinkWorkoutControl.formatAnswer(figures)))
        val none = WearLinkWorkoutControl.LiveAnswer.Unavailable(State("ride-1", Phase.NONE, 5L))
        assertEquals(none, WearLinkWorkoutControl.parseAnswer(WearLinkWorkoutControl.formatAnswer(none)))
        assertNull(WearLinkWorkoutControl.parseAnswer("ERROR bad_request"))
    }

    private fun session(loopback: Loopback, capabilities: Set<String> = setOf("hr")): Pair<WearLinkSession, Loopback.Link> {
        val link = loopback.connect()
        val hello = WearLinkProtocol.Hello(WearLinkProtocol.VERSION, capabilities, loopback.trust.tokens.getValue(loopback.phoneAddress), "Pixel")
        return (WearLinkClient.hello(link.clientConnection, hello) as WearLinkOutcome.Ok).value to link
    }

    @Test
    fun `live is served only by a watch that announced it, a watch from before answers a bad request`() {
        val token = WearLinkToken.generate()
        val old = Loopback().also { it.trust.tokens[it.phoneAddress] = token }
        val (oldSession, _) = session(old)
        val refused = oldSession.workoutLive("ride-1")
        assertEquals(WearLinkOutcome.Refused(WearLinkProtocol.ErrorCode.BAD_REQUEST), refused)
        assertEquals(WearLinkOutcome.Refused(WearLinkProtocol.ErrorCode.BAD_REQUEST), oldSession.workoutControl(Control(Command.LAP, "ride-1")))
        oldSession.close()

        val handler = MemoryHandler(announced = setOf("hr", WearLinkWorkoutControl.CAPABILITY_LIVE, WearLinkWorkoutControl.CAPABILITY_NEXT))
        handler.liveAnswer = { WearLinkWorkoutControl.LiveAnswer.Figures(live.copy(sessionId = it.sessionId)) }
        handler.controlAnswer = { control, _ -> State(control.sessionId, Phase.RECORDING, 9L) }
        val fresh = Loopback(handler = handler).also { it.trust.tokens[it.phoneAddress] = token }
        val (session, _) = session(fresh)
        assertEquals(WearLinkOutcome.Ok(WearLinkWorkoutControl.LiveAnswer.Figures(live)), session.workoutLive("ride-1"))
        assertEquals(WearLinkOutcome.Ok(State("ride-1", Phase.RECORDING, 9L)), session.workoutControl(Control(Command.LAP, "ride-1")))
        session.close()
    }

    @Test
    fun `the announcement of a watch from before holds neither capability, and a phone from before may announce them unheard`() {
        assertFalse(WearLinkWorkoutControl.announced(Command.LIVE, setOf("wc", "wg", "wq")))
        assertFalse(WearLinkWorkoutControl.announced(Command.LAP, setOf("wc", "wg", "wq")))
        assertTrue(WearLinkWorkoutControl.announced(Command.PAUSE, emptySet()))
        assertTrue(WearLinkWorkoutControl.announced(Command.LIVE, setOf("lv")))
        assertTrue(WearLinkWorkoutControl.announced(Command.LAP, setOf("nx")))
        val token = WearLinkToken.generate()
        val loopback = Loopback().also { it.trust.tokens[it.phoneAddress] = token }
        val (session, _) = session(loopback, setOf("hr", "lv", "nx", "zz"))
        // The server records the announcement after its answer to the hello: a round trip puts it behind us.
        session.ping()
        session.close()
        assertEquals(setOf("hr", "lv", "nx", "zz"), loopback.handler.phoneAnnounced)
    }

    @Test
    fun `a pause waits behind no live and no hold on a busy link`() {
        val token = WearLinkToken.generate()
        val handler = MemoryHandler(announced = setOf("hr", WearLinkWorkoutControl.CAPABILITY_LIVE))
        val holdEnded = java.util.concurrent.atomic.AtomicLong(0)
        // A `watch` holds up to ten seconds unless the phone's next request waits; a pause answers at once.
        handler.controlAnswer = { control, requestWaiting ->
            if (control.command == Command.WATCH) {
                val until = System.nanoTime() + 10_000_000_000L
                while (!requestWaiting() && System.nanoTime() < until) Thread.sleep(5)
                holdEnded.set(System.nanoTime())
            }
            State(control.sessionId, if (control.command == Command.PAUSE) Phase.PAUSED else Phase.RECORDING, 1L)
        }
        handler.liveAnswer = { WearLinkWorkoutControl.LiveAnswer.Figures(live) }
        val loopback = Loopback(handler = handler).also { it.trust.tokens[it.phoneAddress] = token }
        val (session, link) = session(loopback)
        val out = link.clientConnection.output
        val started = System.nanoTime()
        // Three requests in one write: the hold, a pause, a live.
        out.write(
            (WearLinkWorkoutControl.formatControl(Control(Command.WATCH, "ride-1", known = Phase.RECORDING)) + "\n" +
                WearLinkWorkoutControl.formatControl(Control(Command.PAUSE, "ride-1")) + "\n" +
                WearLinkWorkoutControl.formatControl(Control(Command.LIVE, "ride-1")) + "\n").toByteArray(),
        )
        out.flush()
        val reader = LineReader(link.clientConnection.input)
        val replies = List(3) { reader.readLine() }
        assertTrue(replies[0]!!.startsWith("WS "))
        assertTrue(replies[1]!!.contains(" paused "))
        assertTrue(replies[2]!!.startsWith("WL "))
        assertTrue("the hold ended for the waiting request, not after ten seconds", (holdEnded.get() - started) < 3_000_000_000L)
        session.close()
    }
}
