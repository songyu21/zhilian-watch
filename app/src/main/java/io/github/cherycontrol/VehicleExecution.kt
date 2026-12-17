package io.github.cherycontrol

import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** The Activity, widget and widget configuration share one serialized vehicle queue. */
object VehicleExecution {
    private val queue=Executors.newSingleThreadExecutor()
    private val pending=AtomicInteger()
    val isBusy get()=pending.get()>0
    val executor=Executor { work ->execute({work.run()}) }
    /** Completion runs after this work relinquishes its busy slot, before the next queued job. */
    fun execute(work: ()->Unit,completed: ()->Unit={}) {
        pending.incrementAndGet()
        try {queue.execute {try {work()} finally {pending.decrementAndGet()};completed()}}
        catch(e: Exception) {pending.decrementAndGet();throw e}
    }
}
