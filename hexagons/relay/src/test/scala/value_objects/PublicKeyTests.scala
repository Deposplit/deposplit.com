/*
 * The MIT License
 *
 * Copyright (c) 2026 Squeng AG
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package value_objects

import org.bouncycastle.crypto.generators.MLDSAKeyPairGenerator
import org.bouncycastle.crypto.params.MLDSAKeyGenerationParameters
import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPrivateKeyParameters
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters
import org.bouncycastle.crypto.signers.MLDSASigner

import java.security.SecureRandom
import java.util.Base64

class PublicKeyTests extends munit.FunSuite:

  private val encoder = Base64.getUrlEncoder.withoutPadding

  // Generates a fresh ML-DSA-65 keypair; returns (PublicKey, private key seed).
  private def generateKeyPair(): (PublicKey, Array[Byte]) =
    val gen = MLDSAKeyPairGenerator()
    gen.init(MLDSAKeyGenerationParameters(SecureRandom(), MLDSAParameters.ml_dsa_65))
    val pair = gen.generateKeyPair()
    val pubBytes = pair.getPublic.asInstanceOf[MLDSAPublicKeyParameters].getEncoded
    val privBytes = pair.getPrivate.asInstanceOf[MLDSAPrivateKeyParameters].getSeed
    val publicKey = PublicKey.fromBase64Url(encoder.encodeToString(pubBytes)).getOrElse(fail("keypair setup failed"))
    (publicKey, privBytes)

  private def sign(privateKeyBytes: Array[Byte], message: Array[Byte]): Signature =
    val signer = MLDSASigner()
    signer.init(true, MLDSAPrivateKeyParameters(MLDSAParameters.ml_dsa_65, privateKeyBytes))
    signer.update(message, 0, message.length)
    val sigBytes = signer.generateSignature()
    Signature.fromBase64Url(encoder.encodeToString(sigBytes)).getOrElse(fail("sign failed"))

  // --- Parsing ---

  test("invalid base64url is rejected") {
    assert(PublicKey.fromBase64Url("not!!valid@@base64").isLeft)
  }

  // PublicKey is not pinned to ML-DSA-65's exact 1,952-byte
  // size, only a generous sanity bound (1..4096 bytes). A shorter or longer key than today's is no
  // longer, by itself, a parsing error; exact-length validation against a known algorithm happens
  // wherever a CipherSuite is actually asserted (see KeyRotationsServiceTests).

  test("empty is rejected") {
    val empty = encoder.encodeToString(Array.emptyByteArray)
    assert(PublicKey.fromBase64Url(empty).isLeft)
  }

  test("more than 4096 bytes is rejected") {
    val long = encoder.encodeToString(Array.fill(4097)(0x01.toByte))
    assert(PublicKey.fromBase64Url(long).isLeft)
  }

  test("a length other than today's within the sanity bound is accepted") {
    val short = encoder.encodeToString(Array.fill(16)(0x01.toByte))
    assert(PublicKey.fromBase64Url(short).isRight)
  }

  test("exactly 1952 bytes is accepted") {
    val valid = encoder.encodeToString(Array.fill(1952)(0x02.toByte))
    assert(PublicKey.fromBase64Url(valid).isRight)
  }

  test("toBase64Url round-trips") {
    val bytes = Array.fill(1952)(0x03.toByte)
    val b64 = encoder.encodeToString(bytes)
    val pk = PublicKey.fromBase64Url(b64).getOrElse(fail("parse failed"))
    assertEquals(pk.toBase64Url, b64)
  }

  // --- Signature verification ---

  test("verify returns true for a valid signature") {
    val (pk, privBytes) = generateKeyPair()
    val message = "hello deposplit".getBytes("UTF-8")
    val signature = sign(privBytes, message)
    assert(pk.verify(message, signature))
  }

  test("verify returns false for a tampered message") {
    val (pk, privBytes) = generateKeyPair()
    val message = "hello deposplit".getBytes("UTF-8")
    val signature = sign(privBytes, message)
    val tampered = "hello depospliz".getBytes("UTF-8")
    assert(!pk.verify(tampered, signature))
  }

  test("verify returns false for a key or a signature of the wrong length, rather than throwing") {
    val (pk, privBytes) = generateKeyPair()
    val message = "hello deposplit".getBytes("UTF-8")
    val signature = sign(privBytes, message)
    val shortKey = PublicKey.fromBytes(pk.toBytes.take(32)).getOrElse(fail("bad fixture key"))
    val shortSignature = Signature.fromBytes(signature.toBytes.take(64)).getOrElse(fail("bad fixture signature"))
    assert(!shortKey.verify(message, signature))
    assert(!pk.verify(message, shortSignature))
  }

  test("verify returns false for a different key") {
    val (pk, _) = generateKeyPair()
    val (_, privBytes2) = generateKeyPair()
    val message = "hello deposplit".getBytes("UTF-8")
    val signature = sign(privBytes2, message)
    assert(!pk.verify(message, signature))
  }
