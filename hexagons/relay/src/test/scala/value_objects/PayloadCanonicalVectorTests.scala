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

import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPrivateKeyParameters
import org.bouncycastle.crypto.signers.MLDSASigner

import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import java.util.UUID

/** Cross-platform interop vector for `PayloadCanonical.forOpen`'s byte construction — mirrors the existing hand-derived
  * SSS test vectors (`ShamirTest.kt` / `ShamirSecretSharingTests.swift`). ML-DSA-65 sign/verify interop across
  * BouncyCastle/CryptoKit is proven by iOS verifying these very signatures; what this vector actually exercises is the
  * *canonical byte construction* itself — a field-order or encoding slip on any one platform would silently produce a
  * different signature than the other three even though each platform's own sign/verify round-trips fine internally.
  *
  * Identical fixed inputs, keypair, and expected outputs are checked into
  * `hexagons/phon/src/test/scala/value_objects/svo/PayloadCanonicalVectorTests.scala`,
  * `Android/hexagon/src/test/kotlin/com/deposplit/value_objects/PayloadCanonicalVectorTest.kt` and
  * `iOS/hexagon/Tests/PayloadCanonicalVectorTests.swift`. All four must produce byte-identical canonical bytes, and the
  * three on BouncyCastle the same signature for the same 32-byte private key seed.
  *
  * A public key is 1,952 bytes and a signature 3,309, so both are pinned by their SHA-256 here, and iOS alone carries
  * the signatures in full. They are signed in ML-DSA's deterministic mode, which only these vectors use: the apps sign
  * hedged. The keys inside the signed payloads are 32-byte fillers, because the construction does not depend on a key's
  * length and the expected strings stay readable.
  */
class PayloadCanonicalVectorTests extends munit.FunSuite:

  // Private key seed: bytes 0x00..0x1f. Not a real identity — a fixed, reproducible fixture.
  private val privateKeySeed: Array[Byte] = (0 until 32).map(_.toByte).toArray
  private val expectedPublicKeySha256 = "d666806e11cee19a7c989f7445f90dd419cf4d2d51db8c0fdb4c0f0a542238c9"
  private val expectedSignatureSha256 = "c7cfbe39702d52857e69c6536b494e682ffdd92d36aa05d1a2d48d2f15926961"

  private val privateKey = MLDSAPrivateKeyParameters(MLDSAParameters.ml_dsa_65, privateKeySeed)
  private val publicKeyBytes: Array[Byte] = privateKey.getPublicKeyParameters.getEncoded

  private def sha256(bytes: Array[Byte]): String =
    HexFormat.of.formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

  private def sign(canon: Array[Byte]): Array[Byte] =
    val signer = MLDSASigner()
    signer.init(true, privateKey)
    signer.update(canon, 0, canon.length)
    signer.generateSignature()

  private def verifies(canon: Array[Byte]): Boolean =
    val pk = PublicKey.fromBytes(publicKeyBytes).getOrElse(fail("bad fixture key"))
    pk.verify(canon, Signature.fromBytes(sign(canon)).getOrElse(fail("bad fixture signature")))

  private val secretId = SecretId(UUID.fromString("11111111-1111-1111-1111-111111111111"))
  private val recipientKey = PublicKey.fromBytes(Array.fill(32)(0x02.toByte)).getOrElse(fail("bad fixture key"))
  // Any non-empty bytes will do: this vector checks the canonical construction, not the box that seals a label.
  private val sealedLabel = SealedLabel.fromBytes(Array[Byte](6, 7, 8, 9, 10)).getOrElse(fail("bad fixture label"))
  private val secretCreatedAt = Instant.parse("2026-01-01T00:00:00Z")
  private val ciphertext: Array[Byte] = Array[Byte](1, 2, 3, 4, 5)
  // k/n, then mimeType — each appended at the end of the field sequence in turn, so the fields
  // above are byte-identical to the vector that predates them.
  private val k = Some(2)
  private val n = Some(3)
  private val mimeType = Some(MimeType("text/plain"))

  test("forOpen produces the fixed canonical bytes") {
    val canon = PayloadCanonical.forOpen(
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
    val expected =
      "11111111-1111-1111-1111-111111111111\ndeposit\nAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI\nBgcICQo=\n1767225600000\nAQIDBAU=\n2\n3\ntext/plain"
    assertEquals(new String(canon, "UTF-8"), expected)
  }

  test("signing the canonical bytes with the fixed seed reproduces the fixed signature") {
    val canon = PayloadCanonical.forOpen(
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
    assertEquals(sha256(publicKeyBytes), expectedPublicKeySha256)
    assertEquals(sha256(sign(canon)), expectedSignatureSha256)
  }

  test("the fixed signature verifies against the fixed public key via PublicKey.verify") {
    val canon = PayloadCanonical.forOpen(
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
    assert(verifies(canon))
  }

  // ---------------------------------------------------------------------------
  // forOpen for a withdrawal — the same construction with every optional field absent, which is
  // the shape no other vector covers: four trailing empty lines, and a transaction type that
  // exists only in the wire value being signed.
  // ---------------------------------------------------------------------------

  private val expectedWithdrawalSignatureSha256 = "4f4e0726b30bf2783acf71bbc299f3faf2e28de470806acebe1070ac77e778f0"

  private def withdrawalCanon: Array[Byte] =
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
    assertEquals(new String(withdrawalCanon, "UTF-8"), expected)
  }

  test("signing the withdrawal canonical bytes with the fixed seed reproduces the fixed signature") {
    assertEquals(sha256(sign(withdrawalCanon)), expectedWithdrawalSignatureSha256)
  }

  test("the fixed withdrawal signature verifies against the fixed public key via PublicKey.verify") {
    assert(verifies(withdrawalCanon))
  }

  // ---------------------------------------------------------------------------
  // forRotation — same cross-platform-interop purpose as forOpen above, checked into
  // Android's and iOS's PayloadCanonicalVectorTest/-Tests once their turn comes. Uses the same
  // fixed private key seed as forOpen so both vectors are anchored to one known keypair.
  // ---------------------------------------------------------------------------

  private val rotationRecipientKey = PublicKey.fromBytes(Array.fill(32)(0x03.toByte)).getOrElse(fail("bad fixture key"))
  private val newVerifyKey = PublicKey.fromBytes(Array.fill(32)(0x04.toByte)).getOrElse(fail("bad fixture key"))
  private val newEncKey = EncKey.fromBytes(Array.fill(32)(0x05.toByte)).getOrElse(fail("bad fixture key"))
  // Appended as a 4th line; the fields above are byte-identical to the original vector.
  private val newCipherSuite = CipherSuite.current
  private val expectedRotationSignatureSha256 = "5f1aa7a41a1708003d7a8f0f04c86930c609b1a9853b087c3795b50940a246c8"

  test("forRotation produces the fixed canonical bytes") {
    val canon = PayloadCanonical.forRotation(rotationRecipientKey, newVerifyKey, newEncKey, newCipherSuite)
    val expected =
      "AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM\nBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ\nBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQU\nmldsa65+xwing-v1"
    assertEquals(new String(canon, "UTF-8"), expected)
  }

  test("signing the rotation canonical bytes with the fixed seed reproduces the fixed signature") {
    val canon = PayloadCanonical.forRotation(rotationRecipientKey, newVerifyKey, newEncKey, newCipherSuite)
    assertEquals(sha256(sign(canon)), expectedRotationSignatureSha256)
  }

  test("the fixed rotation signature verifies against the fixed public key via PublicKey.verify") {
    val canon = PayloadCanonical.forRotation(rotationRecipientKey, newVerifyKey, newEncKey, newCipherSuite)
    assert(verifies(canon))
  }

  // ---------------------------------------------------------------------------
  // forHeartbeat — same cross-platform-interop purpose as forOpen/forRotation above,
  // checked into Android's and iOS's PayloadCanonicalVectorTest/-Tests once their turn comes.
  // Uses the same fixed private key seed as forOpen/forRotation so all three vectors are anchored
  // to one known keypair.
  // ---------------------------------------------------------------------------

  private val heartbeatOwnerKey = PublicKey.fromBytes(Array.fill(32)(0x06.toByte)).getOrElse(fail("bad fixture key"))
  // Deliberately out of sorted order in the fixture to prove forHeartbeat sorts before joining —
  // a naive pass-through would silently disagree with a platform that assembled the list differently.
  private val heartbeatSecretIds = Seq(
    UUID.fromString("33333333-3333-3333-3333-333333333333"),
    UUID.fromString("11111111-1111-1111-1111-111111111111"),
    UUID.fromString("22222222-2222-2222-2222-222222222222")
  )
  // Appended as a 4th line, with milliseconds that are not zero, so a platform that drops them
  // on the way through cannot pass by accident.
  private val heartbeatEmittedAt = Instant.parse("2026-01-02T03:04:05.678Z")
  private val expectedHeartbeatSignatureSha256 = "3207ff73f5c23df3ef392bc89c2dbdf1c1b6422015072fb18ac7d7bda23334d3"

  test("forHeartbeat produces the fixed canonical bytes, sorted regardless of input order") {
    val canon =
      PayloadCanonical.forHeartbeat(heartbeatOwnerKey, heartbeatSecretIds, optedOut = false, heartbeatEmittedAt)
    val expected =
      "BgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgY\n11111111-1111-1111-1111-111111111111,22222222-2222-2222-2222-222222222222,33333333-3333-3333-3333-333333333333\nfalse\n1767323045678"
    assertEquals(new String(canon, "UTF-8"), expected)
  }

  test("signing the heartbeat canonical bytes with the fixed seed reproduces the fixed signature") {
    val canon =
      PayloadCanonical.forHeartbeat(heartbeatOwnerKey, heartbeatSecretIds, optedOut = false, heartbeatEmittedAt)
    assertEquals(sha256(sign(canon)), expectedHeartbeatSignatureSha256)
  }

  test("the fixed heartbeat signature verifies against the fixed public key via PublicKey.verify") {
    val canon =
      PayloadCanonical.forHeartbeat(heartbeatOwnerKey, heartbeatSecretIds, optedOut = false, heartbeatEmittedAt)
    assert(verifies(canon))
  }

  // ── Wire timestamps ────────────────────────────────────────────────────────
  // The same table is checked into phon's, Android's and iOS's suites, so all four read any timestamp's text to the
  // same millisecond and write that millisecond back the same way.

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
