# Instructions for Use

Deposplit splits a secret into pieces and entrusts each piece to a different person. A number of
them that you choose is enough to put it back together; fewer learn nothing about it. All you need
is the app — and at least two people who use it too.

Where both are shown, Android is on the left and the iPhone on the right; the other screenshots
show Android. The steps are the same on both, and where a label differs, the iPhone's follows in
brackets.

## 1. Create your pseudonym

1. Open Deposplit.
2. Under *Your pseudonym*, enter a name your future contacts will know you by.
3. Tap **Get started**.

There is no account, no e-mail address and no password. Your pseudonym stays on your phone and is
passed on only inside your QR code.

![The sign-in screen with the pseudonym Alice entered](/assets/images/instructions/en/1-pseudonym.png)

## 2. Add a contact

Best done in person, with both phones at hand:

1. One of you taps the QR icon (*My QR code*) at the top of the app.
2. The other taps the people icon (*Contacts*), then **Scan QR code**, and points the camera at the
   code.
3. Swap roles and repeat.

Both of you have to add each other: Deposplit only takes on pieces from people in your contacts.

If you cannot meet, **Enter contact manually** accepts the other person's pseudonym and keys
instead; it then asks how sure you are that the keys really are theirs.

| Android | iPhone |
|---|---|
| ![My QR Code](/assets/images/instructions/en/2-qr-code.png) | ![My QR Code on an iPhone](/assets/images/instructions/en/2-qr-code-iphone.png) |

![Contacts, still empty, offering Scan QR code and Enter contact manually](/assets/images/instructions/en/2-add-contact.png)

## 3. Share a secret

1. On **My shared Secrets**, tap **Split & share a secret**.
2. Give the secret a *Label* — the people holding the pieces will see it — then type the secret or
   choose a photo of it.
3. Under *Recipients*, tick the people who are to hold a piece, and choose how many of them are
   *Required to reconstruct* (iPhone: *Threshold*).
4. Tap **Split & share** (iPhone: **Deposit**).

Good to know:

- Leave some margin. With *2 of 4*, any two of the four are enough, so losing one or two phones
  costs nothing.
- If the app asks *Are you sure?*, it has spotted a weakness in your numbers. Read why before you
  tap **Deposit Anyway**.
- The recipients' apps collect their pieces the next time they are opened. Until then, the secret
  is marked *Unrecoverable* or shows a warning; this clears up by itself.
- Up to three secrets at a time are free of charge — see [Price](/price).

| Android | iPhone |
|---|---|
| ![Split & Share Secret, filled in: BitLocker, four recipients, 2 of 4](/assets/images/instructions/en/3-split-share.png) | ![Split & Share on an iPhone, filled in: BitLocker, four recipients, threshold 2 of 4](/assets/images/instructions/en/3-split-share-iphone.png) |
| ![My shared Secrets, listing BitLocker with its four holders](/assets/images/instructions/en/3-shared-secrets.png) | ![My shared Secrets on an iPhone: 2FA, Seed Phrase with a Margin of one warning, and BitLocker](/assets/images/instructions/en/3-shared-secrets-iphone.png) |

## 4. Recover a secret

1. On **My shared Secrets**, tap the secret, then **Fetch share copies**.
2. Ask the people holding the pieces to approve — in person, by phone, or however you usually reach
   them.
3. Once enough of them have, open the secret again and tap **Reconstruct** (iPhone:
   **Reconstruct secret…**). Your phone first asks you to unlock it by fingerprint, face or PIN.
4. Done with the secret? Tap **Clear fetched copies**. The holders keep their pieces, so you can
   recover it again at any time.

![The secret with three of four holders approved and Reconstruct enabled](/assets/images/instructions/en/4-reconstruct.png)
![The reconstructed secret, with its integrity confirmed](/assets/images/instructions/en/4-secret.png)

**Holding a piece for someone else?** When a contact wants to reconstruct a secret, Deposplit lets
you know with a notification. Under **Requests**, tap **Approve** — but only once you have made
sure, in person or by phone, that the request really comes from them. Otherwise, tap **Deny**.

| Android | iPhone |
|---|---|
| ![Requests, with a retrieval request from Bob to approve or deny](/assets/images/instructions/en/4-request.png) | ![Requests on an iPhone, with a retrieval request from Bob to approve or deny](/assets/images/instructions/en/4-request-iphone.png) |
