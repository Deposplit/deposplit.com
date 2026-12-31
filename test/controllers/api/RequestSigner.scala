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

package controllers.api

import org.apache.pekko.util.ByteString
import org.bouncycastle.crypto.generators.MLDSAKeyPairGenerator
import org.bouncycastle.crypto.params.MLDSAKeyGenerationParameters
import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPrivateKeyParameters
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters
import org.bouncycastle.crypto.signers.MLDSASigner
import play.api.mvc.AnyContentAsRaw
import play.api.test.FakeRequest

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/** Wraps a freshly generated ML-DSA-65 keypair and produces signed FakeRequests. Signs in the deterministic mode, so
  * that signing the same bytes twice gives the same signature.
  */
class RequestSigner:

  private val b64url = Base64.getUrlEncoder.withoutPadding

  private val gen = new MLDSAKeyPairGenerator()
  gen.init(new MLDSAKeyGenerationParameters(new SecureRandom(), MLDSAParameters.ml_dsa_65))
  private val pair = gen.generateKeyPair()
  private val privKey = pair.getPrivate.asInstanceOf[MLDSAPrivateKeyParameters]
  private val pubKey = pair.getPublic.asInstanceOf[MLDSAPublicKeyParameters]

  val publicKeyHeader: String = b64url.encodeToString(pubKey.getEncoded)

  private def sha256Hex(bytes: Array[Byte]): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).map("%02x".format(_)).mkString

  /** `clockAheadMs` stamps the nonce as a client whose clock runs that far ahead of this one would. */
  def authHeaders(
      method: String,
      path: String,
      body: Array[Byte] = Array.empty,
      clockAheadMs: Long = 0
  ): Seq[(String, String)] =
    val nonce = s"${System.currentTimeMillis() + clockAheadMs}.${UUID.randomUUID().toString.take(8)}"
    val canon = s"$nonce\n${method.toUpperCase}\n$path\n${sha256Hex(body)}".getBytes("UTF-8")
    Seq(
      "X-Deposplit-Verify-Key" -> publicKeyHeader,
      "X-Deposplit-Nonce" -> nonce,
      "X-Deposplit-Signature" -> b64url.encodeToString(rawSign(canon))
    )

  private def rawSign(bytes: Array[Byte]): Array[Byte] =
    val signer = new MLDSASigner()
    signer.init(true, privKey)
    signer.update(bytes, 0, bytes.length)
    signer.generateSignature()

  // ── Payload-level signatures (senderSignature / recipientSignature) ────────
  // Mirrors hexagons/relay's PayloadCanonical byte-for-byte — see that object for the
  // rationale (epoch-millis timestamps, lowercase UUIDs) behind this exact construction.

  /** Signs an `openShareRequest` payload. `secretCreatedAt` is the ISO-8601 wire string (e.g. "2026-01-01T00:00:00Z");
    * `sealedLabel` and `ciphertext` are the standard-base64 strings as they appear on the wire. `k`/`n`/`mimeType` are
    * appended at the end of the sequence, mirroring PayloadCanonical.
    */
  def signOpen(
      secretId: String,
      transactionType: String,
      recipientKey: String,
      sealedLabel: String,
      secretCreatedAt: String,
      ciphertext: Option[String] = None,
      k: Option[Int] = None,
      n: Option[Int] = None,
      mimeType: Option[String] = None
  ): String =
    val epochMs = java.time.Instant.parse(secretCreatedAt).toEpochMilli
    val canon = Seq(
      secretId,
      transactionType,
      recipientKey,
      sealedLabel,
      epochMs.toString,
      ciphertext.getOrElse(""),
      k.fold("")(_.toString),
      n.fold("")(_.toString),
      mimeType.getOrElse("")
    )
      .mkString("\n")
      .getBytes("UTF-8")
    b64url.encodeToString(rawSign(canon))

  /** Signs a `respondToShareRequest` payload. `ciphertext` is the standard-base64 string as it appears on the wire.
    */
  def signRespond(requestId: String, approved: Boolean, ciphertext: Option[String] = None): String =
    val canon = Seq(requestId, if approved then "approved" else "denied", ciphertext.getOrElse(""))
      .mkString("\n")
      .getBytes("UTF-8")
    b64url.encodeToString(rawSign(canon))

  /** Signs a `pushRotation` payload — mirrors `PayloadCanonical.forRotation`. `recipientKey`/`newVerifyKey`/`newEncKey`
    * are base64url public key strings as they appear on the wire; `newCipherSuite` is the wire cipher-suite string,
    * appended last.
    */
  def signRotation(recipientKey: String, newVerifyKey: String, newEncKey: String, newCipherSuite: String): String =
    val canon = Seq(recipientKey, newVerifyKey, newEncKey, newCipherSuite).mkString("\n").getBytes("UTF-8")
    b64url.encodeToString(rawSign(canon))

  /** Signs a `pushHeartbeat` payload — mirrors `PayloadCanonical.forHeartbeat`. `secretIds` is sorted before joining,
    * same as the relay's own construction. `emittedAt` is the ISO-8601 wire string, signed as epoch milliseconds.
    */
  def signHeartbeat(ownerKey: String, secretIds: Seq[String], optedOut: Boolean, emittedAt: String): String =
    val epochMs = java.time.Instant.parse(emittedAt).toEpochMilli
    val canon = Seq(ownerKey, secretIds.sorted.mkString(","), optedOut.toString, epochMs.toString)
      .mkString("\n")
      .getBytes("UTF-8")
    b64url.encodeToString(rawSign(canon))

  def get(path: String) =
    FakeRequest("GET", path).withHeaders(authHeaders("GET", path)*)

  def delete(path: String) =
    FakeRequest("DELETE", path).withHeaders(authHeaders("DELETE", path)*)

  def post(path: String, body: Array[Byte]): FakeRequest[AnyContentAsRaw] =
    FakeRequest("POST", path)
      .withHeaders((authHeaders("POST", path, body) :+ ("Content-Type" -> "application/json"))*)
      .withRawBody(ByteString(body))

  def patch(path: String, body: Array[Byte]): FakeRequest[AnyContentAsRaw] =
    FakeRequest("PATCH", path)
      .withHeaders((authHeaders("PATCH", path, body) :+ ("Content-Type" -> "application/json"))*)
      .withRawBody(ByteString(body))
