package com.example.akplayer.online

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal fun <T> fetchInOrder(count: Int, parallelism: Int, fetch: (Int) -> T, consume: (Int, T) -> Unit) {
    if (count <= 0) return
    val width = minOf(parallelism, count)
    val pool = Executors.newFixedThreadPool(width)
    val pending = ArrayDeque<Future<T>>()
    var next = 0
    try {
        repeat(count) { index ->
            while (next < count && pending.size < width) {
                val i = next++
                pending.addLast(pool.submit(Callable { fetch(i) }))
            }
            val value = try {
                pending.removeFirst().get()
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            }
            consume(index, value)
        }
    } finally {
        pool.shutdownNow()
    }
}
