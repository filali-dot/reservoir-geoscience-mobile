package com.reservoirgeoscience.mobile.data

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object DoubleArrayCodec {
    fun encode(a: DoubleArray): ByteArray {
        val buf = ByteBuffer.allocate(a.size * 8).order(ByteOrder.LITTLE_ENDIAN)
        buf.asDoubleBuffer().put(a)
        return buf.array()
    }

    fun decode(b: ByteArray): DoubleArray {
        val out = DoubleArray(b.size / 8)
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asDoubleBuffer().get(out)
        return out
    }
}
