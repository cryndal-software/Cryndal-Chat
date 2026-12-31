/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.crypto

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure-Kotlin BIP-340 Schnorr signature implementation over secp256k1.
 * Used exclusively to sign decentralized Nostr relay rendezvous events
 * without requiring any Cryndal central server or native C++ libraries.
 */
object Secp256k1Schnorr {

    private val P = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F", 16)
    private val N = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16)
    private val GX = BigInteger("79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798", 16)
    private val GY = BigInteger("483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8", 16)
    private val THREE = BigInteger.valueOf(3)
    private val SEVEN = BigInteger.valueOf(7)
    private val EXP_SQRT = P.add(BigInteger.ONE).shiftRight(2)
    private val random = SecureRandom()

    data class Point(val x: BigInteger, val y: BigInteger)

    private val G = Point(GX, GY)

    fun deriveSecretFromSeed(seedBytes: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256").digest("cryndal-secp256k1|".toByteArray() + seedBytes)
        var d = BigInteger(1, digest).mod(N)
        if (d == BigInteger.ZERO) d = BigInteger.ONE
        return to32Bytes(d)
    }

    fun deriveXOnlyPublicKey(secret32: ByteArray): ByteArray {
        val d0 = BigInteger(1, secret32)
        require(d0 > BigInteger.ZERO && d0 < N) { "Invalid secp256k1 secret key" }
        val p = scalarMul(G, d0) ?: error("Point at infinity")
        return to32Bytes(p.x)
    }

    fun sign(secret32: ByteArray, msg32: ByteArray, auxRand32: ByteArray = ByteArray(32).also { random.nextBytes(it) }): ByteArray {
        require(secret32.size == 32 && msg32.size == 32 && auxRand32.size == 32)
        val d0 = BigInteger(1, secret32)
        require(d0 > BigInteger.ZERO && d0 < N)

        val p = scalarMul(G, d0) ?: error("Point at infinity")
        val d = if (!p.y.testBit(0)) d0 else N.subtract(d0)
        val px = to32Bytes(p.x)

        val auxHash = taggedHash("BIP0340/aux", auxRand32)
        val dBytes = to32Bytes(d)
        val t = ByteArray(32) { i -> (dBytes[i].toInt() xor auxHash[i].toInt()).toByte() }

        val rand = taggedHash("BIP0340/nonce", t + px + msg32)
        val k0 = BigInteger(1, rand).mod(N)
        require(k0 != BigInteger.ZERO) { "Zero nonce" }

        val rPoint = scalarMul(G, k0) ?: error("R at infinity")
        val k = if (!rPoint.y.testBit(0)) k0 else N.subtract(k0)
        val rx = to32Bytes(rPoint.x)

        val eHash = taggedHash("BIP0340/challenge", rx + px + msg32)
        val e = BigInteger(1, eHash).mod(N)
        val s = k.add(e.multiply(d)).mod(N)

        return rx + to32Bytes(s)
    }

    fun verify(pubKey32: ByteArray, msg32: ByteArray, sig64: ByteArray): Boolean {
        if (pubKey32.size != 32 || msg32.size != 32 || sig64.size != 64) return false
        val px = BigInteger(1, pubKey32)
        if (px >= P) return false
        val p = liftX(px) ?: return false

        val r = BigInteger(1, sig64.copyOfRange(0, 32))
        val s = BigInteger(1, sig64.copyOfRange(32, 64))
        if (r >= P || s >= N) return false

        val e = BigInteger(1, taggedHash("BIP0340/challenge", sig64.copyOfRange(0, 32) + pubKey32 + msg32)).mod(N)
        val sG = scalarMul(G, s)
        val eP = scalarMul(p, e)
        val negEP = eP?.let { Point(it.x, P.subtract(it.y)) }
        val rPoint = addPoints(sG, negEP) ?: return false
        if (rPoint.y.testBit(0)) return false
        return rPoint.x == r
    }

    fun taggedHash(tag: String, data: ByteArray): ByteArray {
        val sha = MessageDigest.getInstance("SHA-256")
        val tagHash = sha.digest(tag.toByteArray(Charsets.UTF_8))
        sha.reset()
        sha.update(tagHash)
        sha.update(tagHash)
        sha.update(data)
        return sha.digest()
    }

    fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun fromHex(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0)
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun liftX(x: BigInteger): Point? {
        val c = x.modPow(THREE, P).add(SEVEN).mod(P)
        val y = c.modPow(EXP_SQRT, P)
        if (y.modPow(BigInteger.TWO, P) != c) return null
        val evenY = if (!y.testBit(0)) y else P.subtract(y)
        return Point(x, evenY)
    }

    private fun addPoints(p1: Point?, p2: Point?): Point? {
        if (p1 == null) return p2
        if (p2 == null) return p1
        if (p1.x == p2.x && p1.y != p2.y) return null
        val lam = if (p1.x == p2.x) {
            val num = THREE.multiply(p1.x).multiply(p1.x).mod(P)
            val den = BigInteger.TWO.multiply(p1.y).modInverse(P)
            num.multiply(den).mod(P)
        } else {
            val num = p2.y.subtract(p1.y).mod(P)
            val den = p2.x.subtract(p1.x).modInverse(P)
            num.multiply(den).mod(P)
        }
        val x3 = lam.multiply(lam).subtract(p1.x).subtract(p2.x).mod(P)
        val y3 = lam.multiply(p1.x.subtract(x3)).subtract(p1.y).mod(P)
        return Point(x3, y3)
    }

    private fun scalarMul(point: Point, scalar: BigInteger): Point? {
        var result: Point? = null
        var current: Point? = point
        var k = scalar
        while (k > BigInteger.ZERO) {
            if (k.testBit(0)) {
                result = addPoints(result, current)
            }
            current = addPoints(current, current)
            k = k.shiftRight(1)
        }
        return result
    }

    private fun to32Bytes(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(32)
        if (raw.size >= 32) {
            System.arraycopy(raw, raw.size - 32, out, 0, 32)
        } else {
            System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
        }
        return out
    }
}
