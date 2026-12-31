/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.p2p

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.nio.ByteBuffer

object PacketType {
    const val HELLO: Byte = 1
    const val CHAT_TEXT: Byte = 2
    const val FILE_META: Byte = 3
    const val FILE_CHUNK: Byte = 4
    const val FILE_COMPLETE: Byte = 5
    const val PING: Byte = 11
    const val PONG: Byte = 12
    const val MESH_ENVELOPE: Byte = 13
    const val MSG_ACK: Byte = 14
    const val PROFILE_SYNC: Byte = 15
    const val CHAT_ACTION: Byte = 16 // Reactions, Edit, Delete, Read Receipt (SEEN), Typing
}

data class P2pFrame(
    val type: Byte,
    val payload: ByteArray
)

object P2pFraming {
    private const val MAX_FRAME_BYTES = 2 * 1024 * 1024 // 2 MB cap per frame

    fun writeFrame(out: DataOutputStream, type: Byte, payload: ByteArray) {
        synchronized(out) {
            out.writeInt(1 + payload.size)
            out.writeByte(type.toInt())
            out.write(payload)
            out.flush()
        }
    }

    fun readFrame(input: DataInputStream): P2pFrame? {
        val totalLen = try {
            input.readInt()
        } catch (_: EOFException) {
            return null
        }
        if (totalLen <= 0 || totalLen > MAX_FRAME_BYTES) {
            throw IllegalStateException("Invalid P2P frame length: $totalLen")
        }
        val type = input.readByte()
        val payloadLen = totalLen - 1
        val payload = ByteArray(payloadLen)
        input.readFully(payload)
        return P2pFrame(type = type, payload = payload)
    }

    fun encodeFileChunkBody(fileId: String, chunkIndex: Int, data: ByteArray): ByteArray {
        val idBytes = fileId.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(4 + idBytes.size + 4 + data.size)
            .putInt(idBytes.size)
            .put(idBytes)
            .putInt(chunkIndex)
            .put(data)
            .array()
    }

    data class DecodedFileChunk(
        val fileId: String,
        val chunkIndex: Int,
        val data: ByteArray
    )

    fun decodeFileChunkBody(body: ByteArray): DecodedFileChunk {
        val buf = ByteBuffer.wrap(body)
        val idLen = buf.int
        require(idLen in 1..256) { "Invalid fileId length" }
        val idBytes = ByteArray(idLen)
        buf.get(idBytes)
        val chunkIndex = buf.int
        val data = ByteArray(buf.remaining())
        buf.get(data)
        return DecodedFileChunk(
            fileId = String(idBytes, Charsets.UTF_8),
            chunkIndex = chunkIndex,
            data = data
        )
    }
}
