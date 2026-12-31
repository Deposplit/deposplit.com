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

import driven_ports.persistence.ShareRepository
import org.bouncycastle.crypto.generators.MLDSAKeyPairGenerator
import org.bouncycastle.crypto.params.MLDSAKeyGenerationParameters
import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPrivateKeyParameters
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters
import org.bouncycastle.crypto.signers.MLDSASigner
import value_objects.*

import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID

// ---------------------------------------------------------------------------
// In-memory test double — no mocking framework needed.
// PublicKey equality uses toBase64Url since Array[Byte] lacks value equality.
// ---------------------------------------------------------------------------
class InMemoryShareRepository extends ShareRepository:

  private var requests: Seq[ShareRequest] = Seq.empty

  private def sameKey(a: PublicKey, b: PublicKey): Boolean =
    a.toBase64Url == b.toBase64Url

  override def saveShareRequest(request: ShareRequest): Unit =
    requests = requests :+ request

  override def getShareRequestById(id: UUID): Option[ShareRequest] =
    requests.find(_.id == id)

  override def getShareRequestsAsSender(
      senderKey: PublicKey,
      transactionType: Option[ShareTransactionType],
      state: Option[ShareRequestState]
  ): Seq[ShareRequest] =
    requests.filter(r =>
      sameKey(r.senderKey, senderKey) &&
        transactionType.forall(_ == r.transactionType) &&
        state.forall(_ == r.state)
    )

  override def getShareRequestsAsRecipient(
      recipientKey: PublicKey,
      transactionType: Option[ShareTransactionType],
      state: Option[ShareRequestState]
  ): Seq[ShareRequest] =
    requests.filter(r =>
      sameKey(r.recipientKey, recipientKey) &&
        transactionType.forall(_ == r.transactionType) &&
        state.forall(_ == r.state)
    )

  override def hasActiveDeposit(secretId: SecretId, recipientKey: PublicKey): Boolean =
    requests.exists(r =>
      r.secretId == secretId &&
        sameKey(r.recipientKey, recipientKey) &&
        r.transactionType == ShareTransactionType.Deposit &&
        r.state != ShareRequestState.Denied
    )

  override def hasPendingRequest(
      secretId: SecretId,
      senderKey: PublicKey,
      recipientKey: PublicKey,
      transactionType: ShareTransactionType
  ): Boolean =
    requests.exists(r =>
      r.secretId == secretId &&
        sameKey(r.senderKey, senderKey) &&
        sameKey(r.recipientKey, recipientKey) &&
        r.transactionType == transactionType &&
        r.state == ShareRequestState.Pending
    )

  override def updateShareRequest(
      requestId: UUID,
      state: ShareRequestState,
      respondedAt: Instant,
      ciphertext: Option[Array[Byte]],
      recipientSignature: Signature
  ): Unit =
    requests = requests.map(r =>
      if r.id == requestId then
        r.copy(
          state = state,
          respondedAt = Some(respondedAt),
          ciphertext = ciphertext,
          recipientSignature = Some(recipientSignature)
        )
      else r
    )

  override def deleteShareRequestById(id: UUID): Unit =
    requests = requests.filterNot(_.id == id)

  override def deleteShareRequestsExcept(
      recipientKey: PublicKey,
      senderKey: PublicKey,
      secretId: SecretId,
      keeping: UUID
  ): Unit =
    requests = requests.filterNot(r =>
      sameKey(r.recipientKey, recipientKey) &&
        sameKey(r.senderKey, senderKey) &&
        r.secretId == secretId &&
        r.id != keeping
    )

  override def deleteShareRequestsLastChangedBefore(cutoff: Instant): Int =
    val (expired, kept) = requests.partition(r => r.respondedAt.getOrElse(r.requestedAt).isBefore(cutoff))
    requests = kept
    expired.size

  /** Moves a row's timestamps into the past, as if it had been opened and answered that long ago. */
  def backdate(id: UUID, requestedAt: Instant, respondedAt: Option[Instant]): Unit =
    requests = requests.map(r => if r.id == id then r.copy(requestedAt = requestedAt, respondedAt = respondedAt) else r)

// ---------------------------------------------------------------------------
// Fixtures — real ML-DSA-65 keypairs, since senderSignature/recipientSignature now
// require a genuinely valid signature, not just a well-formed public key.
// ---------------------------------------------------------------------------
object Fixtures:
  private val encoder = Base64.getUrlEncoder.withoutPadding

  final case class KeyPair(publicKey: PublicKey, privateKeySeed: Array[Byte]):
    def sign(bytes: Array[Byte]): Signature =
      val signer = MLDSASigner()
      signer.init(true, MLDSAPrivateKeyParameters(MLDSAParameters.ml_dsa_65, privateKeySeed))
      signer.update(bytes, 0, bytes.length)
      Signature.fromBytes(signer.generateSignature()).getOrElse(throw IllegalStateException("sign failed"))

  def generateKeyPair(): KeyPair =
    val gen = MLDSAKeyPairGenerator()
    gen.init(MLDSAKeyGenerationParameters(SecureRandom(), MLDSAParameters.ml_dsa_65))
    val pair = gen.generateKeyPair()
    val pubBytes = pair.getPublic.asInstanceOf[MLDSAPublicKeyParameters].getEncoded
    val seed = pair.getPrivate.asInstanceOf[MLDSAPrivateKeyParameters].getSeed
    val publicKey = PublicKey.fromBytes(pubBytes).getOrElse(throw IllegalStateException("fixture setup"))
    KeyPair(publicKey, seed)

  val aliceKeys: KeyPair = generateKeyPair()
  val bobKeys: KeyPair = generateKeyPair()
  val charlieKeys: KeyPair = generateKeyPair()

  val alice: PublicKey = aliceKeys.publicKey
  val bob: PublicKey = bobKeys.publicKey
  val charlie: PublicKey = charlieKeys.publicKey
  val ciphertext: Array[Byte] = Array.fill(64)(0xab.toByte)

  def signerFor(pk: PublicKey): KeyPair =
    Seq(aliceKeys, bobKeys, charlieKeys)
      .find(_.publicKey.toBase64Url == pk.toBase64Url)
      .getOrElse(
        throw IllegalArgumentException("no fixture keypair for this public key")
      )

  def freshSecretId(): SecretId = SecretId.random()
  def freshLabel(): SealedLabel = sealedLabel("test secret")
  def sealedLabel(s: String): SealedLabel = SealedLabel.fromBytes(s.getBytes("UTF-8")).toOption.get

// ---------------------------------------------------------------------------
// Tests
// ---------------------------------------------------------------------------
class ShareRequestsServiceTests extends munit.FunSuite:

  import Fixtures.*

  private def newService(): (InMemoryShareRepository, ShareRequestsService) =
    val repo = InMemoryShareRepository()
    (repo, ShareRequestsService(repo))

  /** Signs and opens a share request — the signing counterpart of `service.openShareRequest` used throughout these
    * tests, since a genuinely valid signature is now required.
    *
    * `k`/`n`/`mimeType` default to a valid trio and are only actually threaded through for Deposit/Inventory — silently
    * forced to `None` for Retrieval/Removal regardless of what's passed, since the domain requires them absent there.
    * This keeps every call site predating them (Retrieval/Removal included) compiling unchanged.
    */
  private def open(
      service: ShareRequestsService,
      sender: PublicKey,
      recipient: PublicKey,
      secretId: SecretId,
      label: SealedLabel,
      secretCreatedAt: Instant,
      transactionType: ShareTransactionType,
      ciphertext: Option[Array[Byte]],
      k: Option[Int] = Some(2),
      n: Option[Int] = Some(2),
      mimeType: Option[MimeType] = Some(MimeType("text/plain"))
  ): Either[Error, ShareRequest] =
    val isRoot = transactionType == ShareTransactionType.Deposit || transactionType == ShareTransactionType.Inventory
    val (kk, nn) = if isRoot then (k, n) else (None, None)
    val mt = if isRoot then mimeType else None
    val sig = signerFor(sender).sign(
      PayloadCanonical.forOpen(
        secretId,
        transactionType,
        recipient,
        label,
        secretCreatedAt,
        ciphertext,
        kk,
        nn,
        mt
      )
    )
    service.openShareRequest(
      sender,
      recipient,
      secretId,
      label,
      secretCreatedAt,
      transactionType,
      ciphertext,
      kk,
      nn,
      mt,
      sig
    )

  /** Signs and responds — the signing counterpart of `service.respondToShareRequest`. */
  private def respond(
      service: ShareRequestsService,
      recipient: PublicKey,
      requestId: UUID,
      approved: Boolean,
      ciphertext: Option[Array[Byte]] = None
  ): Either[Error, ShareRequest] =
    val sig = signerFor(recipient).sign(PayloadCanonical.forRespond(requestId, approved, ciphertext))
    service.respondToShareRequest(recipient, requestId, approved, ciphertext, sig)

  private def deposit(
      service: ShareRequestsService,
      sender: PublicKey = alice,
      recipient: PublicKey = bob
  ): ShareRequest =
    open(
      service,
      sender,
      recipient,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    ).getOrElse(fail("deposit failed"))

  // --- openShareRequest (Deposit) ---

  test("Deposit stores the request and returns Right") {
    val (_, service) = newService()
    val result = open(
      service,
      alice,
      bob,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
    assert(result.isRight)
    assertEquals(result.getOrElse(fail("not right")).transactionType, ShareTransactionType.Deposit)
  }

  test("Deposit returns BadRequest when ciphertext is absent") {
    val (_, service) = newService()
    val result =
      open(service, alice, bob, freshSecretId(), freshLabel(), Instant.now(), ShareTransactionType.Deposit, None, None)
    assertEquals(result, Left(Error.BadRequest))
  }

  test("openShareRequest returns BadRequest when senderSignature doesn't verify") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val label = freshLabel()
    val createdAt = Instant.now()
    // Signed by bob's key instead of the caller's (alice) — will not verify against alice.
    val wrongSig = bobKeys.sign(
      PayloadCanonical.forOpen(
        secretId,
        ShareTransactionType.Deposit,
        bob,
        label,
        createdAt,
        Some(ciphertext),
        Some(2),
        Some(2),
        Some(MimeType("text/plain"))
      )
    )
    val result = service.openShareRequest(
      alice,
      bob,
      secretId,
      label,
      createdAt,
      ShareTransactionType.Deposit,
      Some(ciphertext),
      Some(2),
      Some(2),
      Some(MimeType("text/plain")),
      wrongSig
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  test("openShareRequest returns BadRequest when senderSignature covers tampered fields") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val label = freshLabel()
    val createdAt = Instant.now()
    // Valid signature over a different label than what's actually submitted.
    val sig = aliceKeys.sign(
      PayloadCanonical.forOpen(
        secretId,
        ShareTransactionType.Deposit,
        bob,
        sealedLabel("other label"),
        createdAt,
        Some(ciphertext),
        Some(2),
        Some(2),
        Some(MimeType("text/plain"))
      )
    )
    val result = service.openShareRequest(
      alice,
      bob,
      secretId,
      label,
      createdAt,
      ShareTransactionType.Deposit,
      Some(ciphertext),
      Some(2),
      Some(2),
      Some(MimeType("text/plain")),
      sig
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  test("Deposit returns Conflict when an active Deposit already exists (pending)") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
    val result = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
    assertEquals(result, Left(Error.Conflict))
  }

  test("Deposit returns Conflict when an active Deposit already exists (approved)") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val req = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
      .getOrElse(fail("deposit failed"))
    respond(service, bob, req.id, approved = true)
    val result = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
    assertEquals(result, Left(Error.Conflict))
  }

  test("Deposit allows re-deposit after denial") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val req = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
      .getOrElse(fail("deposit failed"))
    respond(service, bob, req.id, approved = false)
    val result = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
    assert(result.isRight)
  }

  // --- respondToShareRequest (Deposit) ---

  test("Approving a Deposit delivers and clears ciphertext") {
    val (repo, service) = newService()
    val req = deposit(service)
    val result = respond(service, bob, req.id, approved = true)
    assert(result.isRight)
    val responded = result.getOrElse(fail("not right"))
    assertEquals(responded.state, ShareRequestState.Approved)
    assert(java.util.Arrays.equals(responded.ciphertext.getOrElse(Array.empty[Byte]), ciphertext))
    assert(responded.recipientSignature.isDefined)
    // Relay clears the ciphertext
    assertEquals(repo.getShareRequestById(req.id).flatMap(_.ciphertext), None)
  }

  test("Denying a Deposit clears ciphertext and marks Denied") {
    val (repo, service) = newService()
    val req = deposit(service)
    val result = respond(service, bob, req.id, approved = false)
    assert(result.isRight)
    assertEquals(result.getOrElse(fail("not right")).state, ShareRequestState.Denied)
    assertEquals(repo.getShareRequestById(req.id).flatMap(_.ciphertext), None)
  }

  test("respondToShareRequest Deposit returns NotFound for unknown id") {
    val (_, service) = newService()
    assertEquals(respond(service, bob, UUID.randomUUID(), approved = true), Left(Error.NotFound))
  }

  test("respondToShareRequest Deposit returns Forbidden when caller is not the recipient") {
    val (_, service) = newService()
    val req = deposit(service)
    assertEquals(respond(service, charlie, req.id, approved = true), Left(Error.Forbidden))
  }

  test("respondToShareRequest returns Conflict when request is not Pending") {
    val (_, service) = newService()
    val req = deposit(service)
    respond(service, bob, req.id, approved = true)
    assertEquals(respond(service, bob, req.id, approved = true), Left(Error.Conflict))
  }

  test("respondToShareRequest returns BadRequest when recipientSignature doesn't verify") {
    val (_, service) = newService()
    val req = deposit(service)
    // Signed by charlie instead of the caller (bob).
    val wrongSig = charlieKeys.sign(PayloadCanonical.forRespond(req.id, approved = true, None))
    val result = service.respondToShareRequest(bob, req.id, approved = true, None, wrongSig)
    assertEquals(result, Left(Error.BadRequest))
  }

  test("respondToShareRequest returns BadRequest when recipientSignature covers a different decision") {
    val (_, service) = newService()
    val req = deposit(service)
    // Validly signed by bob, but over "denied" while the call claims "approved".
    val sig = bobKeys.sign(PayloadCanonical.forRespond(req.id, approved = false, None))
    val result = service.respondToShareRequest(bob, req.id, approved = true, None, sig)
    assertEquals(result, Left(Error.BadRequest))
  }

  // --- openShareRequest (Retrieval / Removal) ---

  test("Retrieval request returns Conflict when a pending one already exists") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val pickUp = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
      .getOrElse(fail("deposit failed"))
    open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Retrieval,
      None
    )
    val result = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Retrieval,
      None
    )
    assertEquals(result, Left(Error.Conflict))
  }

  test("Retrieval and Removal requests can coexist as pending") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val pickUp = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
      .getOrElse(fail("deposit failed"))
    open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Retrieval,
      None
    )
    assert(
      open(
        service,
        alice,
        bob,
        secretId,
        freshLabel(),
        Instant.now(),
        ShareTransactionType.Removal,
        None
      ).isRight
    )
  }

  // --- respondToShareRequest (Retrieval) ---

  test("Approving Retrieval stores and returns the ciphertext") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val pickUpReq = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
      .getOrElse(fail("deposit failed"))
    val retrieveReq = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Retrieval,
      None
    )
      .getOrElse(fail("retrieve request failed"))
    val result = respond(service, bob, retrieveReq.id, approved = true, Some(ciphertext))
    assert(result.isRight)
    val responded = result.getOrElse(fail("not right"))
    assertEquals(responded.state, ShareRequestState.Approved)
    assert(java.util.Arrays.equals(responded.ciphertext.getOrElse(Array.empty[Byte]), ciphertext))
  }

  test("Approving Retrieval without ciphertext returns BadRequest") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val pickUpReq = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
      .getOrElse(fail("deposit failed"))
    val retrieveReq = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Retrieval,
      None
    )
      .getOrElse(fail("retrieve request failed"))
    assertEquals(respond(service, bob, retrieveReq.id, approved = true, None), Left(Error.BadRequest))
  }

  test("Denying Retrieval marks Denied with no ciphertext") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val pickUpReq = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
      .getOrElse(fail("deposit failed"))
    val retrieveReq = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Retrieval,
      None
    )
      .getOrElse(fail("retrieve request failed"))
    val result = respond(service, bob, retrieveReq.id, approved = false)
    assert(result.isRight)
    assertEquals(result.getOrElse(fail("not right")).state, ShareRequestState.Denied)
    assertEquals(result.getOrElse(fail("not right")).ciphertext, None)
  }

  // --- respondToShareRequest (Removal) ---

  test("Approving Removal removes the other rows for that (secretId, senderKey, recipientKey)") {
    val (repo, service) = newService()
    val secretId = freshSecretId()
    val pickUpReq = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
      .getOrElse(fail("deposit failed"))
    val deleteReq = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Removal,
      None
    )
      .getOrElse(fail("delete request failed"))
    assert(respond(service, bob, deleteReq.id, approved = true).isRight)
    assertEquals(repo.getShareRequestById(pickUpReq.id), None)
  }

  // The sender never learns of a destruction any other way: her Deposit row has just been deleted, and a row that is
  // simply gone means "collected, or never sent". So the answer has to outlive the rows it swept.
  test("Approving Removal keeps the answered Removal row, signed, for the sender to read") {
    val (repo, service) = newService()
    val secretId = freshSecretId()
    open(service, alice, bob, secretId, freshLabel(), Instant.now(), ShareTransactionType.Deposit, Some(ciphertext))
      .getOrElse(fail("deposit failed"))
    val deleteReq =
      open(service, alice, bob, secretId, freshLabel(), Instant.now(), ShareTransactionType.Removal, None)
        .getOrElse(fail("delete request failed"))
    assert(respond(service, bob, deleteReq.id, approved = true).isRight)
    val kept = repo.getShareRequestById(deleteReq.id).getOrElse(fail("the answered Removal row was deleted"))
    assertEquals(kept.state, ShareRequestState.Approved)
    assert(kept.recipientSignature.isDefined)
    assertEquals(
      service.listShareRequests(alice, asSender = true, Some(ShareTransactionType.Removal), None).map(_.map(_.id)),
      Right(Seq(deleteReq.id))
    )
  }

  test("A second holder's Removal approval leaves the first holder's answer untouched") {
    val (repo, service) = newService()
    val secretId = freshSecretId()
    open(service, alice, bob, secretId, freshLabel(), Instant.now(), ShareTransactionType.Deposit, Some(ciphertext))
      .getOrElse(fail("deposit to bob failed"))
    open(service, alice, charlie, secretId, freshLabel(), Instant.now(), ShareTransactionType.Deposit, Some(ciphertext))
      .getOrElse(fail("deposit to charlie failed"))
    val bobRemoval =
      open(service, alice, bob, secretId, freshLabel(), Instant.now(), ShareTransactionType.Removal, None)
        .getOrElse(fail("removal to bob failed"))
    val charlieRemoval =
      open(service, alice, charlie, secretId, freshLabel(), Instant.now(), ShareTransactionType.Removal, None)
        .getOrElse(fail("removal to charlie failed"))
    assert(respond(service, bob, bobRemoval.id, approved = true).isRight)
    assert(respond(service, charlie, charlieRemoval.id, approved = true).isRight)
    assert(repo.getShareRequestById(bobRemoval.id).isDefined)
    assert(repo.getShareRequestById(charlieRemoval.id).isDefined)
  }

  // --- getShareRequest ---

  test("getShareRequest returns the request for the sender") {
    val (_, service) = newService()
    val req = deposit(service)
    assert(service.getShareRequest(alice, req.id).isRight)
  }

  test("getShareRequest returns the request for the recipient") {
    val (_, service) = newService()
    val req = deposit(service)
    assert(service.getShareRequest(bob, req.id).isRight)
  }

  test("getShareRequest returns Forbidden for an unrelated caller") {
    val (_, service) = newService()
    val req = deposit(service)
    assertEquals(service.getShareRequest(charlie, req.id), Left(Error.Forbidden))
  }

  test("getShareRequest returns NotFound for unknown id") {
    val (_, service) = newService()
    assertEquals(service.getShareRequest(alice, UUID.randomUUID()), Left(Error.NotFound))
  }

  // --- listShareRequests ---

  test("listShareRequests as sender returns Deposit requests deposited by caller") {
    val (_, service) = newService()
    val req = deposit(service)
    val result = service.listShareRequests(alice, asSender = true, Some(ShareTransactionType.Deposit), None)
    assert(result.isRight)
    assertEquals(result.getOrElse(Seq.empty).map(_.id), Seq(req.id))
  }

  test("listShareRequests as recipient returns Deposit requests directed at caller") {
    val (_, service) = newService()
    deposit(service)
    val result = service.listShareRequests(bob, asSender = false, Some(ShareTransactionType.Deposit), None)
    assert(result.isRight)
    assertEquals(result.getOrElse(Seq.empty).size, 1)
  }

  test("listShareRequests filters by state correctly") {
    val (_, service) = newService()
    val req = deposit(service)
    respond(service, bob, req.id, approved = true)
    val pending = service.listShareRequests(alice, asSender = true, None, Some(ShareRequestState.Pending))
    val approved = service.listShareRequests(alice, asSender = true, None, Some(ShareRequestState.Approved))
    assertEquals(pending.getOrElse(Seq.empty).size, 0)
    assertEquals(approved.getOrElse(Seq.empty).size, 1)
  }

  // --- deleteShareRequestById ---

  test("deleteShareRequestById removes the row for the authenticated recipient") {
    val (repo, service) = newService()
    val req = deposit(service)
    assertEquals(service.deleteShareRequestById(bob, req.id), Right(()))
    assertEquals(repo.getShareRequestById(req.id), None)
  }

  test("deleting an approved Deposit leaves a Retrieval and a Removal opened meanwhile in place") {
    val (repo, service) = newService()
    val secretId = freshSecretId()
    val pickUp = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
      .getOrElse(fail("deposit failed"))
    val retrieve = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Retrieval,
      None
    )
      .getOrElse(fail("retrieve request failed"))
    val remove = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Removal,
      None
    )
      .getOrElse(fail("removal request failed"))
    respond(service, bob, pickUp.id, approved = true)
    service.deleteShareRequestById(alice, pickUp.id)
    assertEquals(repo.getShareRequestById(pickUp.id), None)
    assertEquals(repo.getShareRequestById(retrieve.id).map(_.state), Some(ShareRequestState.Pending))
    assertEquals(repo.getShareRequestById(remove.id).map(_.state), Some(ShareRequestState.Pending))
  }

  test("deleteShareRequestById returns Forbidden when caller is not sender or recipient") {
    val (_, service) = newService()
    val req = deposit(service)
    assertEquals(service.deleteShareRequestById(charlie, req.id), Left(Error.Forbidden))
  }

  test("deleteShareRequestById returns NotFound for unknown id") {
    val (_, service) = newService()
    assertEquals(service.deleteShareRequestById(bob, UUID.randomUUID()), Left(Error.NotFound))
  }

  // --- Withdrawal (holder → owner push) ---

  private def withdrawal(service: ShareRequestsService, secretId: SecretId): Either[Error, ShareRequest] =
    open(service, bob, alice, secretId, freshLabel(), Instant.now(), ShareTransactionType.Withdrawal, None)

  test("Withdrawal is created Approved, with no response phase, and reaches the owner as recipient") {
    val (_, service) = newService()
    val created = withdrawal(service, freshSecretId()).getOrElse(fail("withdrawal failed"))
    assertEquals(created.state, ShareRequestState.Approved)
    assert(created.respondedAt.isDefined)
    assertEquals(created.recipientSignature, None)
    val inbox = service
      .listShareRequests(alice, asSender = false, Some(ShareTransactionType.Withdrawal), None)
      .getOrElse(fail("not right"))
    assertEquals(inbox.map(_.id), Seq(created.id))
  }

  test("Withdrawal has no conflict check — a second one for the same share is accepted") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    assert(withdrawal(service, secretId).isRight)
    assert(withdrawal(service, secretId).isRight)
  }

  test("Withdrawal returns BadRequest when it carries ciphertext") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val label = freshLabel()
    val createdAt = Instant.now()
    val sig = bobKeys.sign(
      PayloadCanonical
        .forOpen(secretId, ShareTransactionType.Withdrawal, alice, label, createdAt, Some(ciphertext))
    )
    val result = service.openShareRequest(
      bob,
      alice,
      secretId,
      label,
      createdAt,
      ShareTransactionType.Withdrawal,
      Some(ciphertext),
      None,
      None,
      None,
      sig
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  test("Withdrawal returns BadRequest when it carries k/n/mimeType") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val label = freshLabel()
    val createdAt = Instant.now()
    val mt = Some(MimeType("text/plain"))
    val sig = bobKeys.sign(
      PayloadCanonical
        .forOpen(secretId, ShareTransactionType.Withdrawal, alice, label, createdAt, None, Some(2), Some(3), mt)
    )
    val result = service.openShareRequest(
      bob,
      alice,
      secretId,
      label,
      createdAt,
      ShareTransactionType.Withdrawal,
      None,
      Some(2),
      Some(3),
      mt,
      sig
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  test("a picked-up deposit its sender has deleted no longer blocks a fresh deposit for the same pair") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val req = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
      .getOrElse(fail("deposit failed"))
    respond(service, bob, req.id, approved = true)
    service.deleteShareRequestById(alice, req.id)
    val redeposit = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
    assert(redeposit.isRight)
  }

  // --- k/n ---

  test("Deposit stores k and n") {
    val (_, service) = newService()
    val result = open(
      service,
      alice,
      bob,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext),
      k = Some(3),
      n = Some(5)
    )
    val req = result.getOrElse(fail("deposit failed"))
    assertEquals(req.k, Some(3))
    assertEquals(req.n, Some(5))
  }

  test("Deposit returns BadRequest when k or n is missing") {
    val (_, service) = newService()
    val result = open(
      service,
      alice,
      bob,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext),
      k = None,
      n = Some(5)
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  test("Deposit returns BadRequest when k < 2") {
    val (_, service) = newService()
    val result = open(
      service,
      alice,
      bob,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext),
      k = Some(1),
      n = Some(5)
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  test("Deposit returns BadRequest when k > n") {
    val (_, service) = newService()
    val result = open(
      service,
      alice,
      bob,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext),
      k = Some(6),
      n = Some(5)
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  test("Deposit returns BadRequest when n > 255") {
    val (_, service) = newService()
    val result = open(
      service,
      alice,
      bob,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext),
      k = Some(2),
      n = Some(256)
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  test("Retrieval returns BadRequest when k or n is present") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val pickUp = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
      .getOrElse(fail("deposit failed"))
    // Bypass the open() helper's auto-suppression to exercise the domain check directly.
    val canon = PayloadCanonical.forOpen(
      secretId,
      ShareTransactionType.Retrieval,
      bob,
      freshLabel(),
      Instant.now(),
      None,
      Some(2),
      Some(2),
      None
    )
    val sig = aliceKeys.sign(canon)
    val result = service.openShareRequest(
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Retrieval,
      None,
      Some(2),
      Some(2),
      None,
      sig
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  // --- ciphertext size ---
  //
  // The bound is the relay's own operator guard, not any client's secret-size limit, so these pin the relay's number
  // rather than deriving it from what a client would send.
  //
  // These assert on the error alone, never on the whole Either. A failing `assertEquals(result, Left(...))` would ask
  // munit to render the Right side's half-megabyte ciphertext into a diff, which takes long enough to look like a hung
  // build — it did.

  private val maxCiphertext = 512 * 1024

  extension (result: Either[Error, ShareRequest]) private def errorOnly: Option[Error] = result.left.toOption

  test("Deposit accepts a ciphertext exactly at the bound") {
    val (_, service) = newService()
    val result = open(
      service,
      alice,
      bob,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(Array.fill(maxCiphertext)(0xab.toByte))
    )
    assert(result.isRight)
  }

  test("Deposit refuses a ciphertext one byte over the bound") {
    val (_, service) = newService()
    val result = open(
      service,
      alice,
      bob,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(Array.fill(maxCiphertext + 1)(0xab.toByte))
    )
    assertEquals(result.errorOnly, Some(Error.PayloadTooLarge))
  }

  test("Retrieval approval refuses an oversized ciphertext") {
    val (_, service) = newService()
    val dep = deposit(service)
    val retrieval = open(
      service,
      alice,
      bob,
      dep.secretId,
      dep.sealedLabel,
      dep.secretCreatedAt,
      ShareTransactionType.Retrieval,
      None
    ).getOrElse(fail("retrieval failed"))
    val result = respond(service, bob, retrieval.id, approved = true, Some(Array.fill(maxCiphertext + 1)(0xcd.toByte)))
    assertEquals(result.errorOnly, Some(Error.PayloadTooLarge))
  }

  // --- mimeType ---

  test("Deposit stores mimeType") {
    val (_, service) = newService()
    val result = open(
      service,
      alice,
      bob,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext),
      mimeType = Some(MimeType("image/png"))
    )
    val req = result.getOrElse(fail("deposit failed"))
    assertEquals(req.mimeType.map(_.value), Some("image/png"))
  }

  test("Inventory stores mimeType") {
    val (_, service) = newService()
    val result = open(
      service,
      bob,
      alice,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Inventory,
      None,
      mimeType = Some(MimeType("image/jpeg"))
    )
    val req = result.getOrElse(fail("inventory push failed"))
    assertEquals(req.mimeType.map(_.value), Some("image/jpeg"))
  }

  test("Deposit returns BadRequest when mimeType is missing") {
    val (_, service) = newService()
    val result = open(
      service,
      alice,
      bob,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext),
      mimeType = None
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  /** A blank mimeType signs to the same bytes as an absent one — `forOpen` renders both as an empty line — so storing
    * it would let a row claim a type the signature cannot distinguish from claiming none.
    */
  test("Deposit returns BadRequest when mimeType is blank") {
    val (_, service) = newService()
    val result = open(
      service,
      alice,
      bob,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext),
      mimeType = Some(MimeType("   "))
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  /** `forOpen` joins its fields with newlines and escapes nothing, so a control character in a mimeType could forge a
    * field boundary in the signed bytes.
    */
  test("Deposit returns BadRequest when mimeType contains a control character") {
    val (_, service) = newService()
    val result = open(
      service,
      alice,
      bob,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext),
      mimeType = Some(MimeType("text/plain\n2\n3"))
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  test("Retrieval returns BadRequest when mimeType is present") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    val pickUp = open(
      service,
      alice,
      bob,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Deposit,
      Some(ciphertext)
    )
      .getOrElse(fail("deposit failed"))
    // Bypass the open() helper's auto-suppression to exercise the domain check directly.
    val label = freshLabel()
    val createdAt = Instant.now()
    val canon = PayloadCanonical.forOpen(
      secretId,
      ShareTransactionType.Retrieval,
      bob,
      label,
      createdAt,
      None,
      None,
      None,
      Some(MimeType("text/plain"))
    )
    val result = service.openShareRequest(
      alice,
      bob,
      secretId,
      label,
      createdAt,
      ShareTransactionType.Retrieval,
      None,
      None,
      None,
      Some(MimeType("text/plain")),
      aliceKeys.sign(canon)
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  // --- Inventory ---

  test("Inventory self-approves on open — no consent phase") {
    val (_, service) = newService()
    val result = open(
      service,
      bob,
      alice,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Inventory,
      None,
      k = Some(2),
      n = Some(3)
    )
    assert(result.isRight)
    val req = result.getOrElse(fail("push failed"))
    assertEquals(req.state, ShareRequestState.Approved)
    assert(req.respondedAt.isDefined)
    assertEquals(req.recipientSignature, None)
    assertEquals(req.k, Some(2))
    assertEquals(req.n, Some(3))
  }

  test("Inventory is immediately visible to the recipient as approved") {
    val (_, service) = newService()
    open(
      service,
      bob,
      alice,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Inventory,
      None,
      k = Some(2),
      n = Some(3)
    )
    val result = service.listShareRequests(
      alice,
      asSender = false,
      Some(ShareTransactionType.Inventory),
      Some(ShareRequestState.Approved)
    )
    assertEquals(result.getOrElse(Seq.empty).size, 1)
  }

  test("Inventory returns BadRequest when ciphertext is present") {
    val (_, service) = newService()
    val result = open(
      service,
      bob,
      alice,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Inventory,
      Some(ciphertext),
      k = Some(2),
      n = Some(3)
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  test("Inventory returns BadRequest when k/n are invalid") {
    val (_, service) = newService()
    val result = open(
      service,
      bob,
      alice,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Inventory,
      None,
      k = Some(1),
      n = Some(1)
    )
    assertEquals(result, Left(Error.BadRequest))
  }

  test("Inventory never conflicts, even when pushed repeatedly for the same secretId") {
    val (_, service) = newService()
    val secretId = freshSecretId()
    open(
      service,
      bob,
      alice,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Inventory,
      None,
      k = Some(2),
      n = Some(3)
    )
    val result = open(
      service,
      bob,
      alice,
      secretId,
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Inventory,
      None,
      k = Some(2),
      n = Some(3)
    )
    assert(result.isRight)
  }

  test("Inventory rows can be deleted by the recipient once consumed") {
    val (repo, service) = newService()
    val req = open(
      service,
      bob,
      alice,
      freshSecretId(),
      freshLabel(),
      Instant.now(),
      ShareTransactionType.Inventory,
      None,
      k = Some(2),
      n = Some(3)
    )
      .getOrElse(fail("push failed"))
    assertEquals(service.deleteShareRequestById(alice, req.id), Right(()))
    assertEquals(repo.getShareRequestById(req.id), None)
  }

  // --- expireShareRequests ---

  test("expireShareRequests expires a pending Deposit opened before the cutoff, ciphertext and all") {
    val (repo, service) = newService()
    val stale = deposit(service)
    val fresh = deposit(service)
    repo.backdate(stale.id, Instant.now().minus(java.time.Duration.ofDays(29)), None)

    assertEquals(service.expireShareRequests(Instant.now().minus(java.time.Duration.ofDays(28))), 1)
    assertEquals(repo.getShareRequestById(stale.id), None)
    assert(repo.getShareRequestById(fresh.id).isDefined)
  }

  test("expireShareRequests counts from the answer, so a request opened long ago but answered recently stays") {
    val (repo, service) = newService()
    val answered = deposit(service)
    respond(service, bob, answered.id, approved = true).getOrElse(fail("respond failed"))
    val now = Instant.now()
    repo.backdate(answered.id, now.minus(java.time.Duration.ofDays(30)), Some(now.minus(java.time.Duration.ofDays(1))))

    assertEquals(service.expireShareRequests(now.minus(java.time.Duration.ofDays(28))), 0)
    assert(repo.getShareRequestById(answered.id).isDefined)
  }
