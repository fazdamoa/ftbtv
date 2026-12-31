package app.ftbtv.desktop.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class WindowTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun singleInstance_secondLaunchActivatesTheFirst() {
        val first = SingleInstance.acquire(tmp.root)
        assertTrue(first is SingleInstance.Result.Primary)
        val instance = (first as SingleInstance.Result.Primary).instance
        val activated = CountDownLatch(1)
        instance.onActivate = { activated.countDown() }

        assertEquals(SingleInstance.Result.AlreadyRunning, SingleInstance.acquire(tmp.root))
        assertTrue("first instance was asked to show itself", activated.await(5, TimeUnit.SECONDS))

        instance.release()
        val again = SingleInstance.acquire(tmp.root)
        assertTrue("lock is free after release", again is SingleInstance.Result.Primary)
        (again as SingleInstance.Result.Primary).instance.release()
    }

    @Test fun singleInstance_wrongTokenIsIgnored() {
        val instance = (SingleInstance.acquire(tmp.root) as SingleInstance.Result.Primary).instance
        var activated = false
        instance.onActivate = { activated = true }
        val portFile = tmp.root.resolve(SingleInstance.PORT_FILE)
        val port = portFile.readText().trim().split(" ")[0]
        val forged = tmp.newFile("forged.port").apply { writeText("$port not-the-token\n") }
        assertTrue(SingleInstance.signal(forged)) // the connection works …
        Thread.sleep(300)
        assertEquals(false, activated) // … but nothing happens
        instance.release()
    }
}
