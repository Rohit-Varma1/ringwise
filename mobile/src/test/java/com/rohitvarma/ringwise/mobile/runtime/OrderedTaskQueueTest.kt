package com.rohitvarma.ringwise.mobile.runtime

import com.google.android.gms.tasks.TaskCompletionSource
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrderedTaskQueueTest {
    @Test
    fun secondWriteWaitsForTheFirstWrite() {
        val queue = OrderedTaskQueue<Int>()
        val first = TaskCompletionSource<Int>()
        val secondOperation = TaskCompletionSource<Int>()
        var secondStarted = false

        queue.enqueue { first.task }
        val second = queue.enqueue {
            secondStarted = true
            secondOperation.task
        }

        assertFalse(secondStarted)
        first.setResult(1)
        assertTrue(secondStarted)
        assertFalse(second.isComplete)
        secondOperation.setResult(2)

        assertTrue(second.isSuccessful)
        assertEquals(2, second.result)
    }

    @Test
    fun failedWriteDoesNotBlockANewerClear() {
        val queue = OrderedTaskQueue<Int>()
        val first = TaskCompletionSource<Int>()
        val clearOperation = TaskCompletionSource<Int>()

        queue.enqueue { first.task }
        val clear = queue.enqueue { clearOperation.task }
        first.setException(IOException("ring write failed"))
        clearOperation.setResult(3)

        assertTrue(clear.isSuccessful)
        assertEquals(3, clear.result)
    }
}
