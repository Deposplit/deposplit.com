# Gebrauchsanleitung

Deposplit teilt ein Geheimnis in Teile auf und vertraut jeden Teil einer anderen Person an. Eine
selbst gewählte Anzahl davon genügt, um es wieder zusammenzusetzen; wer weniger Teile hat, erfährt
nichts darüber. Nötig sind nur die App – und mindestens zwei Personen, die sie ebenfalls verwenden.

Wo beide abgebildet sind, steht Android links und das iPhone rechts; die übrigen Bildschirmfotos
stammen von Android. Die Schritte sind auf beiden dieselben; wo eine Beschriftung abweicht, steht
die des iPhones in Klammern.

## 1. Pseudonym wählen

1. Deposplit öffnen.
2. Unter *Ihr Pseudonym* einen Namen eingeben, den die künftigen Kontakte wiedererkennen.
3. **Loslegen** antippen.

Es gibt kein Konto, keine E-Mail-Adresse und kein Passwort. Das Pseudonym bleibt auf dem Telefon
und wird nur über den eigenen QR-Code weitergegeben.

![Der Anmeldebildschirm mit dem eingegebenen Pseudonym Alice](/assets/images/instructions/de/1-pseudonym.png)

## 2. Kontakt hinzufügen

Am besten persönlich, mit beiden Telefonen zur Hand:

1. Die eine Person tippt oben in der App auf das QR-Symbol (*Mein QR-Code*).
2. Die andere tippt auf das Personen-Symbol (*Kontakte*), dann auf **QR-Code scannen**, und richtet
   die Kamera auf den Code.
3. Die Rollen tauschen und wiederholen.

Beide müssen einander hinzufügen: Deposplit nimmt Teile nur von Personen aus den eigenen Kontakten
entgegen.

Ist kein Treffen möglich, nimmt **Kontakt manuell erfassen** stattdessen das Pseudonym und die
Schlüssel der anderen Person entgegen; danach fragt die App, wie sicher es ist, dass die Schlüssel
wirklich von ihr stammen.

| Android | iPhone |
|---|---|
| ![Mein QR-Code](/assets/images/instructions/de/2-qr-code.png) | ![Mein QR-Code auf dem iPhone](/assets/images/instructions/de/2-qr-code-iphone.png) |

![Kontakte, noch leer, mit QR-Code scannen und Kontakt manuell erfassen](/assets/images/instructions/de/2-add-contact.png)

## 3. Geheimnis teilen

1. Unter **Meine shared Secrets** auf **Geheimnis aufteilen & verteilen** tippen.
2. Eine *Bezeichnung* vergeben – die Personen mit den Teilen sehen sie –, dann das Geheimnis
   eintippen oder ein Foto davon auswählen.
3. Unter *Empfänger* die Personen ankreuzen, die einen Teil verwahren sollen, und festlegen, wie
   viele davon *Zum Rekonstruieren benötigt* werden (iPhone: *Schwellenwert*).
4. **Aufteilen & verteilen** antippen (iPhone: **Hinterlegen**).

Gut zu wissen:

- Etwas Reserve einplanen. Bei *2 von 4* genügen zwei beliebige der vier; der Verlust von ein oder
  zwei Telefonen kostet also nichts.
- Fragt die App *Sind Sie sicher?*, hat sie eine Schwäche in den gewählten Zahlen entdeckt. Die
  Begründung lohnt sich zu lesen, bevor es mit **Trotzdem hinterlegen** weitergeht.
- Die Apps der Empfänger holen ihre Teile ab, sobald sie das nächste Mal geöffnet werden. Bis dahin
  ist das Geheimnis als *Nicht wiederherstellbar* (iPhone: *Unwiederbringlich*) markiert oder zeigt
  eine Warnung; das erledigt sich von selbst.
- Bis zu drei Geheimnisse gleichzeitig sind kostenlos – siehe [Preis](/price).

| Android | iPhone |
|---|---|
| ![Geheimnis aufteilen & verteilen, ausgefüllt: BitLocker, vier Empfänger, 2 von 4](/assets/images/instructions/de/3-split-share.png) | ![Aufteilen & verteilen auf dem iPhone, ausgefüllt: BitLocker, vier Empfänger, Schwellenwert 2 von 4](/assets/images/instructions/de/3-split-share-iphone.png) |
| ![Meine shared Secrets mit BitLocker und seinen vier Verwahrern](/assets/images/instructions/de/3-shared-secrets.png) | ![Meine shared Secrets auf dem iPhone: 2FA, Seed Phrase (mit dem Hinweis Sicherheitsabstand von eins) und BitLocker](/assets/images/instructions/de/3-shared-secrets-iphone.png) |

## 4. Geheimnis wiederherstellen

1. Unter **Meine shared Secrets** das Geheimnis antippen, dann **Anteil-Kopien einholen**.
2. Die Personen mit den Teilen bitten, die Anfrage zu genehmigen – persönlich, per Telefon oder wie
   sonst üblich.
3. Sobald genug genehmigt haben, das Geheimnis erneut öffnen und **Rekonstruieren** antippen
   (iPhone: **Geheimnis rekonstruieren…**). Zuvor verlangt das Telefon, entsperrt zu werden – per
   Fingerabdruck, Gesicht oder PIN.
4. Fertig mit dem Geheimnis? **Eingeholte Kopien freigeben** antippen. Die Teile bleiben bei ihren
   Verwahrern, das Geheimnis lässt sich also jederzeit wieder zusammensetzen.

![Das Geheimnis mit drei von vier Genehmigungen und aktivem Rekonstruieren](/assets/images/instructions/de/4-reconstruct.png)
![Das rekonstruierte Geheimnis, Integrität bestätigt](/assets/images/instructions/de/4-secret.png)

**Einen Teil für jemand anderen verwahren?** Möchte ein Kontakt ein Geheimnis rekonstruieren,
meldet Deposplit das mit einer Mitteilung. Unter **Anfragen** dann **Genehmigen** antippen – aber
erst, wenn persönlich oder per Telefon geklärt ist, dass die Anfrage wirklich von dieser Person
stammt. Sonst **Verweigern**.

| Android | iPhone |
|---|---|
| ![Anfragen, mit einer Abrufanfrage von Bob zum Genehmigen oder Verweigern](/assets/images/instructions/de/4-request.png) | ![Anfragen auf dem iPhone, mit einer Abrufanfrage von Bob zum Genehmigen oder Verweigern](/assets/images/instructions/de/4-request-iphone.png) |
