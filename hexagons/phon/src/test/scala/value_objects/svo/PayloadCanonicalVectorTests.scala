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

package value_objects.svo

import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPrivateKeyParameters
import org.bouncycastle.crypto.signers.MLDSASigner

import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import java.util.UUID

/** phon's copy of the cross-platform interop vector for `PayloadCanonical` — the fourth independent implementation of
  * the signed byte sequence, alongside `hexagons/relay`'s, Android's and iOS's.
  *
  * The fixed inputs, keypair and expected outputs below are the same ones checked into
  * `hexagons/relay/src/test/scala/value_objects/PayloadCanonicalVectorTests.scala`,
  * `Android/hexagon/src/test/kotlin/com/deposplit/value_objects/PayloadCanonicalVectorTest.kt` and
  * `iOS/hexagon/Tests/PayloadCanonicalVectorTests.swift`. All four must produce byte-identical canonical bytes, and the
  * three on BouncyCastle the same signature for the same 32-byte private key seed. A public key is 1,952 bytes and a
  * signature 3,309, so both are pinned by their SHA-256 here, and iOS alone carries the signatures in full. They are
  * signed in ML-DSA's deterministic mode, which only these vectors use. `ShareServiceSignatureTests` exercises these
  * constructions structurally — signatures made here round-trip here — which is exactly the check that cannot notice
  * phon drifting away from the other three in lockstep with itself.
  *
  * This is a port rather than a copy: phon's `PayloadCanonical` takes `UUID`/`Array[Byte]`/`String` where the relay's
  * takes `SecretId`/`PublicKey`/`Label`. The bytes it must produce are identical regardless.
  *
  * The relay's file has a third test per construction, checking the fixed signature back through `PublicKey.verify`.
  * That is not ported: phon has no `PublicKey` value object, and its verification path is `IdentityService.verify`,
  * already covered valid/tampered/wrong-key by `IdentityServiceVerifyTests`.
  */
class PayloadCanonicalVectorTests extends munit.FunSuite:

  // Private key seed: bytes 0x00..0x1f. Not a real identity — a fixed, reproducible fixture.
  private val privateKeySeed: Array[Byte] = (0 until 32).map(_.toByte).toArray
  private val expectedPublicKeySha256 = "d666806e11cee19a7c989f7445f90dd419cf4d2d51db8c0fdb4c0f0a542238c9"

  private val privateKey = MLDSAPrivateKeyParameters(MLDSAParameters.ml_dsa_65, privateKeySeed)

  private def sha256(bytes: Array[Byte]): String =
    HexFormat.of.formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

  private def signatureSha256(canon: Array[Byte]): String =
    val signer = MLDSASigner()
    signer.init(true, privateKey)
    signer.update(canon, 0, canon.length)
    sha256(signer.generateSignature())

  test("the fixed seed derives the fixed public key") {
    assertEquals(sha256(privateKey.getPublicKeyParameters.getEncoded), expectedPublicKeySha256)
  }

  // ---------------------------------------------------------------------------
  // forOpen
  // ---------------------------------------------------------------------------

  private val secretId = UUID.fromString("11111111-1111-1111-1111-111111111111")
  private val recipientKey: Array[Byte] = Array.fill(32)(0x02.toByte)
  // Any non-empty bytes will do: this vector checks the canonical construction, not the box that seals a label.
  private val sealedLabel = Array[Byte](6, 7, 8, 9, 10)
  private val secretCreatedAt = Instant.parse("2026-01-01T00:00:00Z")
  private val ciphertext: Array[Byte] = Array[Byte](1, 2, 3, 4, 5)
  // k/n, then mimeType — each appended at the end of the field sequence in turn, so the fields
  // above are byte-identical to the vector that predates them.
  private val k = Some(2)
  private val n = Some(3)
  private val mimeType = Some(MimeType("text/plain"))
  private val expectedSignatureSha256 = "c7cfbe39702d52857e69c6536b494e682ffdd92d36aa05d1a2d48d2f15926961"

  private def openCanonical(): Array[Byte] =
    PayloadCanonical.forOpen(
      secretId,
      ShareTransactionType.Deposit,
      recipientKey,
      sealedLabel,
      secretCreatedAt,
      Some(ciphertext),
      k,
      n,
      mimeType
    )

  test("forOpen produces the fixed canonical bytes") {
    val expected =
      "11111111-1111-1111-1111-111111111111\ndeposit\nAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI\nBgcICQo=\n1767225600000\nAQIDBAU=\n2\n3\ntext/plain"
    assertEquals(new String(openCanonical(), "UTF-8"), expected)
  }

  test("signing the canonical bytes with the fixed seed reproduces the fixed signature") {
    assertEquals(signatureSha256(openCanonical()), expectedSignatureSha256)
  }

  // ---------------------------------------------------------------------------
  // forOpen for a withdrawal — every optional field absent, so four trailing empty lines.
  // ---------------------------------------------------------------------------

  private val expectedWithdrawalSignatureSha256 = "4f4e0726b30bf2783acf71bbc299f3faf2e28de470806acebe1070ac77e778f0"

  private def withdrawalCanonical(): Array[Byte] =
    PayloadCanonical.forOpen(
      secretId,
      ShareTransactionType.Withdrawal,
      recipientKey,
      sealedLabel,
      secretCreatedAt,
      None
    )

  test("forOpen for a withdrawal produces the fixed canonical bytes") {
    val expected =
      "11111111-1111-1111-1111-111111111111\nwithdrawal\nAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI\nBgcICQo=\n1767225600000\n\n\n\n"
    assertEquals(new String(withdrawalCanonical(), "UTF-8"), expected)
  }

  test("signing the withdrawal canonical bytes with the fixed seed reproduces the fixed signature") {
    assertEquals(signatureSha256(withdrawalCanonical()), expectedWithdrawalSignatureSha256)
  }

  // ---------------------------------------------------------------------------
  // forRotation — uses the same fixed private key seed as forOpen so both vectors are anchored to
  // one known keypair.
  // ---------------------------------------------------------------------------

  private val rotationRecipientKey: Array[Byte] = Array.fill(32)(0x03.toByte)
  private val newVerifyKey: Array[Byte] = Array.fill(32)(0x04.toByte)
  private val newEncKey: Array[Byte] = Array.fill(32)(0x05.toByte)
  // Appended as a 4th line; the fields above are byte-identical to the original vector.
  private val newCipherSuite = CipherSuite.current
  private val expectedRotationSignatureSha256 = "5f1aa7a41a1708003d7a8f0f04c86930c609b1a9853b087c3795b50940a246c8"

  private def rotationCanonical(): Array[Byte] =
    PayloadCanonical.forRotation(rotationRecipientKey, newVerifyKey, newEncKey, newCipherSuite)

  test("forRotation produces the fixed canonical bytes") {
    val expected =
      "AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM\nBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ\nBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQU\nmldsa65+xwing-v1"
    assertEquals(new String(rotationCanonical(), "UTF-8"), expected)
  }

  test("signing the rotation canonical bytes with the fixed seed reproduces the fixed signature") {
    assertEquals(signatureSha256(rotationCanonical()), expectedRotationSignatureSha256)
  }

  // ---------------------------------------------------------------------------
  // forHeartbeat — same fixed private key seed again.
  // ---------------------------------------------------------------------------

  private val heartbeatOwnerKey: Array[Byte] = Array.fill(32)(0x06.toByte)
  // Deliberately out of sorted order in the fixture to prove forHeartbeat sorts before joining —
  // a naive pass-through would silently disagree with a platform that assembled the list differently.
  private val heartbeatSecretIds = Seq(
    UUID.fromString("33333333-3333-3333-3333-333333333333"),
    UUID.fromString("11111111-1111-1111-1111-111111111111"),
    UUID.fromString("22222222-2222-2222-2222-222222222222")
  )
  // Appended as a 4th line, with milliseconds that are not zero.
  private val heartbeatEmittedAt = Instant.parse("2026-01-02T03:04:05.678Z")
  private val expectedHeartbeatSignatureSha256 = "3207ff73f5c23df3ef392bc89c2dbdf1c1b6422015072fb18ac7d7bda23334d3"

  private def heartbeatCanonical(): Array[Byte] =
    PayloadCanonical.forHeartbeat(heartbeatOwnerKey, heartbeatSecretIds, optedOut = false, heartbeatEmittedAt)

  test("forHeartbeat produces the fixed canonical bytes, sorted regardless of input order") {
    val expected =
      "BgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgY\n11111111-1111-1111-1111-111111111111,22222222-2222-2222-2222-222222222222,33333333-3333-3333-3333-333333333333\nfalse\n1767323045678"
    assertEquals(new String(heartbeatCanonical(), "UTF-8"), expected)
  }

  test("signing the heartbeat canonical bytes with the fixed seed reproduces the fixed signature") {
    assertEquals(signatureSha256(heartbeatCanonical()), expectedHeartbeatSignatureSha256)
  }

  // ── Wire timestamps ────────────────────────────────────────────────────────
  // The same table is checked into the relay's, Android's and iOS's suites, so all four read any timestamp's text to
  // the same millisecond and write that millisecond back the same way.

  private val wireInstants = Seq(
    ("2026-10-29T07:27:35Z", 1793258855000L, "2026-10-29T07:27:35.000Z"),
    ("2026-10-29T07:27:35.457Z", 1793258855457L, "2026-10-29T07:27:35.457Z"),
    ("2026-10-29T07:27:35.457123Z", 1793258855457L, "2026-10-29T07:27:35.457Z"),
    ("2026-10-29T07:27:35.457999999Z", 1793258855457L, "2026-10-29T07:27:35.457Z"),
    ("2026-10-29T07:27:35.999999999Z", 1793258855999L, "2026-10-29T07:27:35.999Z")
  )

  test("a wire timestamp is read to the millisecond, cut and never rounded") {
    wireInstants.foreach((text, epochMs, _) =>
      assertEquals(PayloadCanonical.parseWireInstant(text), Some(Instant.ofEpochMilli(epochMs)), text)
    )
  }

  test("a wire timestamp is written with exactly the three fractional digits a signature covers") {
    wireInstants.foreach((text, _, written) =>
      assertEquals(PayloadCanonical.wireInstant(Instant.parse(text)), written, text)
    )
  }

  test("a wire timestamp that is not ISO-8601 is not read") {
    assertEquals(PayloadCanonical.parseWireInstant("2026-10-29 07:27:35.457"), None)
    assertEquals(PayloadCanonical.parseWireInstant(""), None)
  }
