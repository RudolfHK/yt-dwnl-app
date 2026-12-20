package io.github.rudolfhk.audiosaver.core.pipeline

import io.github.rudolfhk.audiosaver.core.pipeline.WorkQueue.Added
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkQueueTest {

    private val queue = WorkQueue<String> { it }

    @Test fun `first add starts a run, later ones wait in order`() {
        assertEquals(Added.StartNow, queue.add("a"))
        assertEquals(emptyList(), queue.waiting.value, "the starting download isn't listed as waiting")
        assertEquals(Added.Waiting(1), queue.add("b"))
        assertEquals(Added.Waiting(2), queue.add("c"))
        assertEquals(listOf("b", "c"), queue.waiting.value)
        assertEquals("a", queue.next())
        assertEquals("b", queue.next())
        assertEquals(listOf("c"), queue.waiting.value)
        assertEquals("c", queue.next())
        assertTrue(queue.isBusy)
        assertNull(queue.next(), "nothing left ends the run")
        assertFalse(queue.isBusy)
        assertEquals(Added.StartNow, queue.add("d"), "a new run starts")
    }

    @Test fun `the same video can't be queued twice or while it runs`() {
        queue.add("a")
        assertEquals(Added.Duplicate, queue.add("a"), "starting")
        queue.next()
        assertEquals(Added.Duplicate, queue.add("a"), "running")
        queue.add("b")
        assertEquals(Added.Duplicate, queue.add("b"), "waiting")
        queue.next()
        assertEquals(Added.Waiting(1), queue.add("a"), "finished: may be downloaded again")
    }

    @Test fun `remove and clear only touch waiting downloads`() {
        queue.add("a")
        queue.add("b")
        queue.add("c")
        assertTrue(queue.remove("b"))
        assertFalse(queue.remove("a"), "the starting one isn't waiting")
        assertEquals(listOf("c"), queue.waiting.value)
        queue.clear()
        assertEquals("a", queue.next())
        assertNull(queue.next())
    }

    @Test fun `startIfIdle refuses while something runs`() {
        assertTrue(queue.startIfIdle("mix"))
        assertFalse(queue.startIfIdle("other mix"))
        assertEquals(Added.Waiting(1), queue.add("song"), "single songs can wait behind a mix")
        assertEquals("mix", queue.next())
        assertEquals("song", queue.next())
        assertNull(queue.next())
        assertTrue(queue.startIfIdle("other mix"))
    }

    @Test fun `abort ends the run and hands back what was waiting`() {
        queue.add("a")
        queue.add("b")
        assertEquals(listOf("a", "b"), queue.abort())
        assertFalse(queue.isBusy)
        assertEquals(emptyList(), queue.waiting.value)
        assertEquals(Added.StartNow, queue.add("c"))
    }

    @Test fun `adds racing with the end of a run are never lost or run twice`() {
        repeat(50) { round ->
            val q = WorkQueue<Int> { it }
            val ran = CopyOnWriteArrayList<Int>()
            val runs = AtomicInteger()
            val total = 200
            val go = CountDownLatch(1)
            // Like the download service: started on StartNow, takes work until next() is null.
            fun runner() {
                runs.incrementAndGet()
                while (true) ran += q.next() ?: break
            }
            val runners = CopyOnWriteArrayList<Thread>()
            val adders = (0 until 4).map { a ->
                thread {
                    go.await()
                    for (i in a until total step 4) {
                        if (q.add(i) == Added.StartNow) runners += thread { runner() }
                    }
                }
            }
            go.countDown()
            adders.forEach { it.join() }
            runners.forEach { it.join() }
            assertEquals((0 until total).toSet(), ran.toSet(), "round $round: every add ran")
            assertEquals(total, ran.size, "round $round: none ran twice")
            assertFalse(q.isBusy)
        }
    }
}
