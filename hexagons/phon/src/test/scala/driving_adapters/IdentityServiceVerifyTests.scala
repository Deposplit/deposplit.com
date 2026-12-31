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
import org.bouncycastle.pqc.crypto.xwing.XWingPrivateKeyParameters
import value_objects.svo.CipherSuite
import value_objects.svo.KeyPairMaterial
import value_objects.svo.TransportSuite
import value_objects.svo.UnsupportedTransportSuiteException

import java.security.MessageDigest
import java.util.Base64
import java.util.HexFormat

/** In-memory ForgettableIdentityStore — no file I/O needed for these tests. */
class InMemoryForgettableIdentityStore extends ForgettableIdentityStore:
  private var registered = false
  private var _pseudonym = ""
  private var _verifyKey, _signKey, _encKey, _decKey: Array[Byte] = Array.empty
  private var _previousDecKey: Option[Array[Byte]] = None
  private var _identityCreatedAt: Option[java.time.Instant] = None

  override def isRegistered(): Boolean = registered

  override def save(
      pseudonym: String,
      verifyKey: Array[Byte],
      signKey: Array[Byte],
      encKey: Array[Byte],
      decKey: Array[Byte]
  ): Unit =
    _pseudonym = pseudonym
    _verifyKey = verifyKey
    _signKey = signKey
    _encKey = encKey
    _decKey = decKey
    _previousDecKey = None
    // Mirrors the real adapters: registration starts a new identity, rotation continues one.
    _identityCreatedAt = Some(java.time.Instant.now())
    registered = true

  override def rotate(
      verifyKey: Array[Byte],
      signKey: Array[Byte],
      encKey: Array[Byte],
      decKey: Array[Byte]
  ): Unit =
    _previousDecKey = Some(_decKey)
    _verifyKey = verifyKey
    _signKey = signKey
    _encKey = encKey
    _decKey = decKey

  override def pseudonym(): String = _pseudonym
  override def verifyKey(): Option[Array[Byte]] = Some(_verifyKey)
  override def signKey(): Array[Byte] = _signKey
  override def encKey(): Option[Array[Byte]] = Some(_encKey)
  override def decKey(): Array[Byte] = _decKey
  override def previousDecKey(): Option[Array[Byte]] = _previousDecKey
  override def identityCreatedAt(): Option[java.time.Instant] = _identityCreatedAt
  override def forget(): Unit = registered = false

/** Mirrors hexagons/relay's PublicKeyTests valid/tampered/wrong-key trio, for `IdentityService.verify` — the phon-side
  * counterpart of the server's `PublicKey.verify`, used to independently re-verify
  * `senderSignature`/`recipientSignature` (see `PayloadCanonical`).
  */
class IdentityServiceVerifyTests extends munit.FunSuite:

  private def newIdentity(): IdentityService =
    val svc = IdentityService(InMemoryForgettableIdentityStore())
    svc.register("test")
    svc

  test("verify returns true for a valid signature") {
    val alice = newIdentity()
    val message = "hello deposplit".getBytes("UTF-8")
    val sig = alice.sign(message)
    assert(alice.verify(message, sig, alice.verifyKey().get))
  }

  test("verify returns false for a tampered message") {
    val alice = newIdentity()
    val message = "hello deposplit".getBytes("UTF-8")
    val sig = alice.sign(message)
    val tampered = "hello depospliz".getBytes("UTF-8")
    assert(!alice.verify(tampered, sig, alice.verifyKey().get))
  }

  test("verify returns false when checked against a different key") {
    val alice = newIdentity()
    val bob = newIdentity()
    val message = "hello deposplit".getBytes("UTF-8")
    val sig = alice.sign(message)
    assert(!bob.verify(message, sig, bob.verifyKey().get))
  }

  test("signing the same message twice gives two signatures, and both verify") {
    val alice = newIdentity()
    val message = "hello deposplit".getBytes("UTF-8")
    val (first, second) = (alice.sign(message), alice.sign(message))
    assert(!first.sameElements(second))
    assert(alice.verify(message, first, alice.verifyKey().get))
    assert(alice.verify(message, second, alice.verifyKey().get))
  }

  test("a generated identity has the current suite's key lengths, and private keys that are 32-byte seeds") {
    val material = newIdentity().generateNewKeyPair()
    assertEquals(material.verifyKey.length, CipherSuite.current.verifyKeyLength)
    assertEquals(material.encKey.length, CipherSuite.current.encKeyLength)
    assertEquals(material.signKey.length, 32)
    assertEquals(material.decKey.length, 32)
  }

  // ---------------------------------------------------------------------------
  // generateNewKeyPair() / activateKeyPair() — the identity-regeneration trigger
  // ---------------------------------------------------------------------------

  test("generateNewKeyPair does not touch storage") {
    val alice = newIdentity()
    val originalVerifyKey = alice.verifyKey().get
    val originalEncKey = alice.encKey().get
    val candidate = alice.generateNewKeyPair()
    assert(!candidate.verifyKey.sameElements(originalVerifyKey))
    assert(!candidate.encKey.sameElements(originalEncKey))
    // Unpersisted — the live identity hasn't moved.
    assert(alice.verifyKey().get.sameElements(originalVerifyKey))
    assert(alice.encKey().get.sameElements(originalEncKey))
  }

  test("activateKeyPair persists the new keys and preserves the pseudonym") {
    val alice = newIdentity()
    val candidate = alice.generateNewKeyPair()
    alice.activateKeyPair(candidate)
    assert(alice.verifyKey().get.sameElements(candidate.verifyKey))
    assert(alice.encKey().get.sameElements(candidate.encKey))
    assertEquals(alice.pseudonym(), "test")
  }

  // A share is sealed to whichever encKey the holder advertised at deposit time. If rotating destroyed the matching
  // decKey outright, a holder who rotates between a deposit and their pickup could never collect it — the row would
  // stay pending and every later poll would fail identically.

  test("decrypt falls back to the decKey displaced by the last rotation") {
    val alice = newIdentity()
    val bob = newIdentity()
    val share = "one share".getBytes("UTF-8")
    val sealedToAlicesOldKey = bob.encrypt(share, alice.encKey().get)

    alice.activateKeyPair(alice.generateNewKeyPair())

    assert(alice.decrypt(sealedToAlicesOldKey).sameElements(share))
  }

  test("decrypt does not reach back past one generation") {
    val alice = newIdentity()
    val bob = newIdentity()
    val sealedToAlicesOldestKey = bob.encrypt("one share".getBytes("UTF-8"), alice.encKey().get)

    alice.activateKeyPair(alice.generateNewKeyPair())
    alice.activateKeyPair(alice.generateNewKeyPair())

    // Deliberate: one generation covers the deposit-to-pickup window, and no more key material than that lingers at
    // rest.
    intercept[Exception](alice.decrypt(sealedToAlicesOldestKey))
  }

  test("sealing involves no key of the sender's own") {
    val alice = newIdentity()
    val bob = newIdentity()
    val sealedBeforeAlicesRotations = alice.encrypt("outgoing".getBytes("UTF-8"), bob.encKey().get)
    alice.activateKeyPair(alice.generateNewKeyPair())
    alice.activateKeyPair(alice.generateNewKeyPair())

    // Bob never needs Alice's key to open it, so however often she rotates, what she sealed opens.
    assert(bob.decrypt(sealedBeforeAlicesRotations).sameElements("outgoing".getBytes("UTF-8")))
  }

  // Only the recipient can open a box, not even the device that sealed it — see docs/security.md.
  test("a sender cannot open a box she sealed for somebody else") {
    val alice = newIdentity()
    val bob = newIdentity()
    val box = alice.encrypt("Bob's share".getBytes("UTF-8"), bob.encKey().get)

    intercept[Exception](alice.decrypt(box))
  }

  test("a box is the tag, the encapsulated key and the ciphertext, with a fresh encapsulation each time") {
    val alice = newIdentity()
    val bob = newIdentity()
    val plaintext = "shhh".getBytes("UTF-8")
    val first = alice.encrypt(plaintext, bob.encKey().get)
    val second = alice.encrypt(plaintext, bob.encKey().get)

    assertEquals(first.length, 1 + 1120 + plaintext.length + 16)
    assert(!first.slice(1, 1121).sameElements(second.slice(1, 1121)))
  }

  test("registering a fresh identity drops the retained key") {
    val alice = IdentityService(InMemoryForgettableIdentityStore())
    alice.register("test")
    val bob = newIdentity()
    val sealedToAlicesOldKey = bob.encrypt("one share".getBytes("UTF-8"), alice.encKey().get)
    alice.activateKeyPair(alice.generateNewKeyPair())

    // Registration is a new identity, not a continuation of the old one, so nothing carries over.
    alice.register("test")

    intercept[Exception](alice.decrypt(sealedToAlicesOldKey))
  }

  test("sign after activateKeyPair verifies against the new key not the old") {
    val alice = newIdentity()
    val oldVerifyKey = alice.verifyKey().get
    val candidate = alice.generateNewKeyPair()
    alice.activateKeyPair(candidate)
    val message = "post-rotation message".getBytes("UTF-8")
    val sig = alice.sign(message)
    assert(alice.verify(message, sig, candidate.verifyKey))
    assert(!alice.verify(message, sig, oldVerifyKey))
  }

  // ---------------------------------------------------------------------------
  // encrypt()/decrypt() suite-tag wire format
  // ---------------------------------------------------------------------------

  test("encrypt prepends the current TransportSuite tag and decrypt round-trips") {
    val alice = newIdentity()
    val bob = newIdentity()
    val plaintext = "a share of a secret".getBytes("UTF-8")

    // Alice (sender) encrypts to Bob's public enc key; Bob (recipient) decrypts with his own
    // private key + Alice's public enc key — the same static-static DH shape ShareService uses.
    val ciphertext = alice.encrypt(plaintext, bob.encKey().get)

    assertEquals(ciphertext.head, TransportSuite.current.tag)
    val decrypted = bob.decrypt(ciphertext)
    assert(decrypted.sameElements(plaintext))
  }

  test("decrypt throws UnsupportedTransportSuiteException for an unrecognized suite tag") {
    val alice = newIdentity()
    val bob = newIdentity()
    val ciphertext = alice.encrypt("hi".getBytes("UTF-8"), bob.encKey().get)
    val tampered = Array(0x7f.toByte) ++ ciphertext.drop(1)

    intercept[UnsupportedTransportSuiteException] {
      bob.decrypt(tampered)
    }
  }

  test("decrypt throws UnsupportedTransportSuiteException for a box of the retired X25519 construction") {
    val bob = newIdentity()
    val retired = Array(2.toByte) ++ Array.fill(32 + 4 + 16)(0x01.toByte)

    intercept[UnsupportedTransportSuiteException] {
      bob.decrypt(retired)
    }
  }

  test("decrypt throws UnsupportedTransportSuiteException for empty ciphertext") {
    val alice = newIdentity()
    val bob = newIdentity()

    intercept[UnsupportedTransportSuiteException] {
      bob.decrypt(Array.emptyByteArray)
    }
  }

  // Sealed labels — the same box as a share, under a key derivation of its own.

  test("sealLabel then openLabel round-trips") {
    val alice = newIdentity()
    val bob = newIdentity()
    val box = alice.sealLabel("Bitcoin seed 🔑", bob.encKey().get)

    assertEquals(box.head, TransportSuite.current.tag)
    assertEquals(bob.openLabel(box), "Bitcoin seed 🔑")
  }

  test("a sealed label does not carry its text in the clear") {
    val alice = newIdentity()
    val bob = newIdentity()
    val box = alice.sealLabel("Bitcoin seed", bob.encKey().get)

    assert(box.indexOfSlice("Bitcoin seed".getBytes("UTF-8").toSeq) < 0)
  }

  test("a share box does not open as a label nor a label box as a share") {
    val alice = newIdentity()
    val bob = newIdentity()
    val shareBox = alice.encrypt("one share".getBytes("UTF-8"), bob.encKey().get)
    val labelBox = alice.sealLabel("one label", bob.encKey().get)

    intercept[Exception](bob.openLabel(shareBox))
    intercept[Exception](bob.decrypt(labelBox))
  }

  test("openLabel falls back to the decKey displaced by the last rotation") {
    val alice = newIdentity()
    val bob = newIdentity()
    val sealedToAlicesOldKey = bob.sealLabel("passport", alice.encKey().get)

    alice.activateKeyPair(alice.generateNewKeyPair())

    assertEquals(alice.openLabel(sealedToAlicesOldKey), "passport")
  }

  // Cross-platform box vectors — the same two boxes, sealed once by BouncyCastle to one fixed recipient key, are opened by
  // iOS, Android and phon alike. HPKE encapsulates afresh for every box, so a box cannot be reproduced byte for byte;
  // what each platform proves is that it opens what was sealed elsewhere, which on iOS means by the other library.
  // Identical fixtures are checked into iOS's IdentityServiceVerifyTests.swift and Android's
  // IdentityServiceVerifyTest.kt.

  // The MIME decoder skips the line breaks and the indentation.
  private def base64(s: String): Array[Byte] = Base64.getMimeDecoder.decode(s)

  private val vectorRecipientDecKey = Array.tabulate[Byte](32)(i => (0x20 + i).toByte)
  private val vectorRecipientEncKey = XWingPrivateKeyParameters(vectorRecipientDecKey).getPublicKeyParameters.getEncoded
  private val vectorRecipientEncKeySha256 = "a1f324bc0701f1234fbba7b11901023b3644f3bb8c6eb4ee4368d7e859eb6228"
  private val bouncyCastleShareBox = base64("""
    A7HyZ+5ylSC5TW9t0y4FqHZcAdHe7+b8w09Mkm9GhzBgRa7dzRHubp6mel1TSMmuXvFlM98lbHjCUyuZCwfM+w5YXWfZbAPdwVfI
    +fs+ffCMU6TIak12f4qkXlzc8VwKg2XOhRkqQ254GFr6/zByeVi+yhpgPIQNHmk0tdCqrBOHyTVhLNsZF6a5mghJJHLuGDljoQmv
    rxvUETR9Qil+PuCHnRPYQJC8vpfLo4+9QmdVYSSm90nAM+6f//szQZ1cMKMImCSLPjFtRrykugHFUmYuosBrNUaGHXC2V0biki8i
    ZfuWJUfYzHbcnglWO/o7Jyij5V+C+V2GPAKjqYDNT764K3s5d8hWFJ3lICtp/2rZ8k/QYbZPjmJcQKhHTbziscVXUmpnQX/3z/xM
    N8Jmv2M4TjT8hrqjjo0LhuxWyHCDLydin1clUz/m5ePhkk1Am/qA43wdvlpRJFmjL5u9paIPNuTd+u+2a/Cl/gy7PohTJlPbSX3E
    /FG1RhN/vsHSGwfK17OZOh1MvniZFNKY7NGhP58Z5kxd0C6v3Ofe7mOG3xhBqQG/OpP/v+hftI7JxIn9CetGm+viYCmC0vmzV+dr
    ftxtB1K68yAZVx6yR4ifr9CL2vvJ4QQFtIp7Z97jJf4+7nmSLgqY5y0+IqFNh7XgffkGG5IQBUrhiNk3fps29BJLI3BmriPKr56b
    /K6pnpYBm4eeJ/cCXkazGt6Ou7gcCJCDkM/R2fmOZ2vx7YHuxnrTCAZWxaymRnZ1uHnB4SJEtkfXw17Gjkyw1eUHPe6C7wZxGiU7
    eqO6QR8INcUzN46IR1B+xpZ79Rq+pK7jJS2inY1zPOq8eaT54ZLT8rYEJDae6/GiK74uhDIW0zwUjZwzaRHQQWYLHloIL5dQRUf3
    sCA+8LGUCPerR3z8QjsmFxKax76ZKgnjay1O5SC/b2Uacieyin6dCp201gaeFoebfmM5R5uIwALEGP+Yn0MnuQULO9dWzEibZe0D
    v8s7yp4xOXp+nfHQUlMlCm8uOmUL3rOcWglnwe1lELxJtPt0A/VVnUXU6+F8gLNUaeqRlxX8ckCroCOP0e+LhI16ZEMDSSyMn5sF
    doMq8JfCuwsMSEYUMaX5siUDeaDzYUBqSHiUuYlMKXrovGsWLu+oZeE3+p2/PzIgVjU4X/aAMihQQZUKAk6eNbK8UvYPctT8HZXW
    lZP3yR4AmRvHXKCfOs7LCo/Mm7lh7eJpuSgZk15sFNwg5fq4bRITUe3wsSJOK83lIL7KwpS8asf0BV7msp/GlGvc3Ahx2NnMe5bm
    4bryni1GVeZnoQ+ZfXmvR3DScc8A2yJZ83wTqsIwwU5Mf6afxFVCeOD/ar35r7qsAHedeP6MQoEDwABJ+oDEr+Hc9PSdpDZH2nH3
    bz3z/jwhpcX/4LWl2RpU83wQ+nM6K383rMC8hmMv026iWISbNuK3CjIYv23tqVBZpxSfxoctF3wRljcQnHj1evprYGDX7h+AU4cQ
    YkI5u85smPVI4bCwYR6TSceU4Dc0Vl4bGqxLVkHJVQ==
  """)
  private val bouncyCastleLabelBox = base64("""
    AzM7wvqKccyScSWF9WYO3G4AWBD46lYQfEmp2Ijq49eUUhkRKiT30L2wMJJ2OjtGfuJ5tOFRyydveubk0Es08KXr5gKuvIQoa9JQ
    As4cDQwlfUXiwX8aO2Esd6FrDhStwQsBzwsXiRIOwSLSwf0XqNElt7rZMaZFF7VqsWk7MFnAWXdcnjR+gV0Lo4r89JVlYhURkXqM
    Q7W9p4Jki6a4N3MRlZ6N+3SWWuF5oXRohe/4UaHdBMwI3EBJbkaAZ5eCskYxf08JchBGAj1xQN3JOS8KJ5eWy/Xohy8egzDMqNCL
    jOgW+XVIqf68DFQOQEo5lokL74trnYxvJWvwiTiA/MyDIuUpNPme8OZr+iC76nu9yXyD5TW8N3djMzV2LwuN+qsYHBAwznOOWLJc
    Pzn9LbS+/RyURYCSe5wByfzSyV+hvIjfX2DW2IQ7R6nhv4WKKDn0CKfIDFA8odNVElKP74FmaG9GvNlQLDLtNhdmD/JkNie4pxo4
    IffCZW04dfmAPp9lQa0MKiUlwdedxyQrhgiTRwSeOdudOOvX5EUvT1ID01jnNp0eqkBazRbravyJ+D8rc82i/SedQp8B/qVdWYgq
    mPkQ00nPffDgkqa69StCx01OR1oIBaHjzFM8/liqmO5+XI9nnPif+qDbkl2+QqF26TwoOxeWp16dEEbS2CIbSW8rooUZHpYDR2XB
    uQurOMLDXycyOGjCr0mc7hUDWMjiI2LBpOYauZ29D/hzE2UJAwVWRUUX12chByq6L5U+4ne93YRuqnEingNGXxogc8ffU1ZkvoIH
    dZ888nDx7Q4MYxrovVksspBDBhr15N82cLqiuqV7udorEE8EIPphjq4FZQaNXlXsngoF52Ex2fEb98jBmHPnMuFgmuB6eC1RoVBP
    CLK5/RoMc9HUIEZp1bWXsBshqCaTveDNrDP0cQLXEyKbCWICe++msp46a/XpDlJcgLVS6tpq/2oFx3VVObzXAu9eAWzsMJzN7+Fn
    RYmDngOXYZp7dhbiJNA45ApYz1dc97R0lY9MwiKu2JYFsBkks3njt7BFk9BeMgz8ACJE7g685jdunAe6KUwuEk7tGNZFPNWrlmyv
    fP3zAPA/DE79e7agFaO1hZGEyKIxBYwBYSgfabLSTvEYnqmS8aqYBQns/GA7IQqJEqgrfMgjGsYhNCHDppiNwGPuHaVC8H9ZwEY9
    z748uAkm/PbeuPon4sR+X81yhiE7f+NUUyrp5Qt4K2HJYa4Vox76AflQmrtlz4jHmx+K5AM94AFyHl4OPJ1crdQnFnwcQuiH2L4p
    /RNtjb6LZR/HpzkeSF4WMHGNZcor9DGJTrgei4PTTo+HIaetKxt/j6VatWbI1r5FiGcL7wIi9qRbwC5a22qZfp75EUeOhBcyQ4Ha
    cEeKNiBfzg3pjjBz20FXIVZGfevrtmDGdypN2qVW0Xdng4p1IacycAmB3aLHC+e9LLrlx/jul3KvOpC19AJkTpZ1+ImCxFLoKOdu
    5iEe1rzydQtinNW6XM6MgCsp6Ga634W3ZFY2ef4=
  """)

  private def vectorRecipient(): IdentityService =
    val recipient = newIdentity()
    val current = recipient.generateNewKeyPair()
    recipient.activateKeyPair(
      KeyPairMaterial(current.verifyKey, current.signKey, vectorRecipientEncKey, vectorRecipientDecKey)
    )
    recipient

  test("the fixed recipient key derives the fixed public key") {
    val digest = MessageDigest.getInstance("SHA-256").digest(vectorRecipientEncKey)
    assertEquals(HexFormat.of.formatHex(digest), vectorRecipientEncKeySha256)
  }

  test("the BouncyCastle vector boxes open") {
    val recipient = vectorRecipient()
    assertEquals(String(recipient.decrypt(bouncyCastleShareBox), "UTF-8"), "a share of a secret")
    assertEquals(recipient.openLabel(bouncyCastleLabelBox), "Bitcoin seed 🔑")
  }
