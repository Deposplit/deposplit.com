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
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters
import org.bouncycastle.crypto.signers.MLDSASigner
import java.util.Base64

/** Raw bytes of a signing-algorithm public key, base64url-encoded on the wire.
  *
  * Not pinned to an exact length, because keys are variable-length by design: a future signing algorithm will not share
  * ML-DSA-65's 1,952-byte key size, so only a generous sanity bound is enforced here. Exact-length validation against a
  * known algorithm happens wherever a [[CipherSuite]] is actually asserted alongside the key (e.g.
  * `KeyRotationsService`).
  */
opaque type PublicKey = Array[Byte]

object PublicKey:
  // A sanity bound only, not algorithm-exact — see the type doc above. Roomy enough for ML-DSA-87, the largest key of
  // the family.
  private val MaxLength = 4096
  private val decoder = Base64.getUrlDecoder
  private val encoder = Base64.getUrlEncoder.withoutPadding

  def fromBase64Url(s: String): Either[String, PublicKey] =
    try
      val bytes = decoder.decode(s)
      if bytes.isEmpty || bytes.length > MaxLength then Left(s"public key must be 1..$MaxLength bytes")
      else Right(bytes)
    catch case _: IllegalArgumentException => Left(s"invalid base64url: $s")

  def fromBytes(bytes: Array[Byte]): Either[String, PublicKey] =
    if bytes.isEmpty || bytes.length > MaxLength then Left(s"public key must be 1..$MaxLength bytes")
    else Right(bytes)

  extension (pk: PublicKey)
    def toBase64Url: String = encoder.encodeToString(pk)
    def toBytes: Array[Byte] = pk

    /** Verifies a `signature` over `message`. Returns false on any error.
      *
      * Dispatches on signing algorithm — a trivial single-branch dispatch today (only ML-DSA-65 exists), structured as
      * a named per-algorithm function so a second algorithm is an additional branch here rather than a rewrite.
      */
    def verify(message: Array[Byte], signature: Signature): Boolean = verifyMlDsa65(pk, message, signature)

  private def verifyMlDsa65(pk: PublicKey, message: Array[Byte], signature: Signature): Boolean =
    try
      val verifier = new MLDSASigner()
      verifier.init(false, new MLDSAPublicKeyParameters(MLDSAParameters.ml_dsa_65, pk))
      verifier.update(message, 0, message.length)
      verifier.verifySignature(signature.toBytes)
    catch case _: Exception => false
