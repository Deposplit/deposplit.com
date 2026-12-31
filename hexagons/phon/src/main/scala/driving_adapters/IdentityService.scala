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

package driving_adapters

import driven_ports.ForgettableIdentityStore
import driving_adapters.ShareEncryption
import driving_ports.ForgettableIdentity
import jakarta.inject.Inject
import value_objects.svo.IdentityIntegrity
import value_objects.svo.IdentityStorageUnavailableException
import value_objects.svo.KeyPairMaterial
import value_objects.svo.TransportSuite
import value_objects.svo.UnsupportedTransportSuiteException
import org.bouncycastle.crypto.generators.MLDSAKeyPairGenerator
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.crypto.params.MLDSAKeyGenerationParameters
import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPrivateKeyParameters
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters
import org.bouncycastle.crypto.params.ParametersWithRandom
import org.bouncycastle.crypto.signers.MLDSASigner
import org.bouncycastle.pqc.crypto.xwing.XWingKeyGenerationParameters
import org.bouncycastle.pqc.crypto.xwing.XWingKeyPairGenerator
import org.bouncycastle.pqc.crypto.xwing.XWingPrivateKeyParameters

import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.time.Instant
import scala.util.Try

class IdentityService @Inject() (identityStore: ForgettableIdentityStore) extends ForgettableIdentity, ShareEncryption:

  override def isRegistered(): Boolean = identityStore.isRegistered()

  /** Derives each public key from its stored private half and compares it to the public key this device hands out. That
    * single question covers every way the two can come apart: key storage emptied while the app's files survived a
    * restore, a keystore blob that no longer decrypts, and public keys restored without the private ones.
    */
  override def integrity(): IdentityIntegrity =
    if !identityStore.isRegistered() then IdentityIntegrity.Intact
    else
      try
        // The private keys are read first on purpose. They are the half that can distinguish locked from empty, so
        // reading the optional public keys ahead of them would report a merely locked device as KeysLost — and
        // KeysLost is what offers to mint a replacement identity over a working one.
        val derivedVerifyKey = IdentityService.verifyKeyOf(identityStore.signKey())
        val derivedEncKey = IdentityService.encKeyOf(identityStore.decKey())
        val matches = (identityStore.verifyKey(), identityStore.encKey()) match
          case (Some(storedVerifyKey), Some(storedEncKey)) =>
            derivedVerifyKey.sameElements(storedVerifyKey) && derivedEncKey.sameElements(storedEncKey)
          case _ => false
        if matches then IdentityIntegrity.Intact else IdentityIntegrity.KeysLost
      catch
        case _: IdentityStorageUnavailableException => IdentityIntegrity.Unreadable
        case _: Exception                           => IdentityIntegrity.KeysLost

  override def register(pseudonym: String): Unit =
    val material = generateKeyPairMaterial()
    identityStore.save(pseudonym, material.verifyKey, material.signKey, material.encKey, material.decKey)

  override def generateNewKeyPair(): KeyPairMaterial = generateKeyPairMaterial()

  override def activateKeyPair(keyPair: KeyPairMaterial): Unit =
    identityStore.rotate(keyPair.verifyKey, keyPair.signKey, keyPair.encKey, keyPair.decKey)

  private def generateKeyPairMaterial(): KeyPairMaterial =
    val random = SecureRandom()

    val signingGenerator = MLDSAKeyPairGenerator()
    signingGenerator.init(MLDSAKeyGenerationParameters(random, MLDSAParameters.ml_dsa_65))
    val signKey = signingGenerator.generateKeyPair().getPrivate.asInstanceOf[MLDSAPrivateKeyParameters].getSeed

    val agreementGenerator = XWingKeyPairGenerator()
    agreementGenerator.init(XWingKeyGenerationParameters(random))
    val decKey = agreementGenerator.generateKeyPair().getPrivate.asInstanceOf[XWingPrivateKeyParameters].getSeed

    KeyPairMaterial(IdentityService.verifyKeyOf(signKey), signKey, IdentityService.encKeyOf(decKey), decKey)

  override def unregister() = identityStore.forget()

  override def pseudonym(): String = identityStore.pseudonym()

  override def identityCreatedAt(): Option[Instant] = identityStore.identityCreatedAt()

  override def verifyKey(): Option[Array[Byte]] = identityStore.verifyKey()

  override def encKey(): Option[Array[Byte]] = identityStore.encKey()

  // Hedged, as FIPS 204 recommends and CryptoKit does: fresh randomness goes into every signature, which guards against
  // fault attacks that a deterministic signer is open to. Signing the same bytes twice therefore gives two signatures.
  override def sign(message: Array[Byte]): Array[Byte] =
    val signer = MLDSASigner()
    signer.init(true, ParametersWithRandom(IdentityService.signingKey(identityStore.signKey()), SecureRandom()))
    signer.update(message, 0, message.length)
    signer.generateSignature()

  override def verify(message: Array[Byte], signature: Array[Byte], publicKey: Array[Byte]): Boolean =
    try
      val verifier = MLDSASigner()
      verifier.init(false, MLDSAPublicKeyParameters(MLDSAParameters.ml_dsa_65, publicKey))
      verifier.update(message, 0, message.length)
      verifier.verifySignature(signature)
    catch case _: Exception => false

  // Sealing involves no key of this device's own: HPKE draws a fresh ephemeral key for every box and discards it once
  // the box is sealed, so not even this device can open what it sealed.
  override def encrypt(plaintext: Array[Byte], recipientEncKey: Array[Byte]): Array[Byte] =
    IdentityService.seal(plaintext, recipientEncKey, IdentityService.ShareInfo)

  override def sealLabel(label: String, recipientEncKey: Array[Byte]): Array[Byte] =
    IdentityService.seal(label.getBytes(StandardCharsets.UTF_8), recipientEncKey, IdentityService.LabelInfo)

  // Malformed UTF-8 decodes to replacement characters rather than failing, as on the other platforms. A label is only
  // ever shown, and the signature over it has already proved who sealed it.
  override def openLabel(sealedLabel: Array[Byte]): String =
    String(unseal(sealedLabel, IdentityService.LabelInfo), StandardCharsets.UTF_8)

  /** Falls back to the decKey displaced by the last rotation when the current one cannot open the box. A share is
    * sealed to whichever encKey the holder advertised at deposit time, so a holder who rotates between a deposit and
    * their pickup would otherwise never be able to collect it: the row stays pending and every later poll fails
    * identically. One generation is enough to cover that window without keeping a keyring.
    */
  override def decrypt(box: Array[Byte]): Array[Byte] = unseal(box, IdentityService.ShareInfo)

  private def unseal(box: Array[Byte], info: Array[Byte]): Array[Byte] =
    val tag = box.headOption.getOrElse(
      throw UnsupportedTransportSuiteException("ciphertext is empty — no transport suite tag")
    )
    if TransportSuite.fromTag(tag).isEmpty then
      throw UnsupportedTransportSuiteException("this share used an encryption scheme this app version doesn't support")
    try IdentityService.open(box, identityStore.decKey(), info)
    catch
      case e: Exception =>
        // The current key's failure is the one worth reporting — the fallback missing or failing too just means there
        // was no earlier generation this box belongs to.
        identityStore
          .previousDecKey()
          .flatMap(previous => Try(IdentityService.open(box, previous, info)).toOption)
          .getOrElse(throw e)

object IdentityService:
  // X-Wing's encapsulated key: an ML-KEM-768 ciphertext of 1,088 bytes, then an ephemeral X25519 public key of 32.
  private val EncapsulatedKeyBytes = 1120
  private val NoAad = Array.emptyByteArray
  private val ShareInfo = "deposplit-share".getBytes(StandardCharsets.UTF_8)
  // HPKE info of its own, so a sealed label can never be opened as a sealed share.
  private val LabelInfo = "deposplit-label".getBytes(StandardCharsets.UTF_8)

  // Both private keys are kept as the 32-byte seed they were generated from, which is far smaller than the expanded key
  // and the one form CryptoKit reads too.
  private def signingKey(signKey: Array[Byte]) = MLDSAPrivateKeyParameters(MLDSAParameters.ml_dsa_65, signKey)

  private def verifyKeyOf(signKey: Array[Byte]): Array[Byte] = signingKey(signKey).getPublicKeyParameters.getEncoded

  private def encKeyOf(decKey: Array[Byte]): Array[Byte] =
    XWingPrivateKeyParameters(decKey).getPublicKeyParameters.getEncoded

  private def hpke() = HPKE(HPKE.mode_base, HPKE.kem_X_WING, HPKE.kdf_HKDF_SHA256, HPKE.aead_CHACHA20_POLY1305)

  private def seal(plaintext: Array[Byte], recipientEncKey: Array[Byte], info: Array[Byte]): Array[Byte] =
    val engine = hpke()
    val parts = engine.seal(engine.deserializePublicKey(recipientEncKey), info, NoAad, plaintext, null, null, null)
    val (ciphertext, encapsulatedKey) = (parts(0), parts(1))
    Array(TransportSuite.current.tag) ++ encapsulatedKey ++ ciphertext

  private def open(box: Array[Byte], decKey: Array[Byte], info: Array[Byte]): Array[Byte] =
    require(box.length > 1 + EncapsulatedKeyBytes, "box too short to carry an encapsulated key")
    val encapsulatedKey = box.slice(1, 1 + EncapsulatedKeyBytes)
    val ciphertext = box.drop(1 + EncapsulatedKeyBytes)
    val engine = hpke()
    engine.open(
      encapsulatedKey,
      engine.deserializePrivateKey(decKey, encKeyOf(decKey)),
      info,
      NoAad,
      ciphertext,
      null,
      null,
      null
    )
