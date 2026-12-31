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

package controllers.phon

import org.scalatestplus.play.*
import play.api.Application
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.test.*
import play.api.test.CSRFTokenHelper.*
import play.api.test.Helpers.*

import java.io.File

/** phon had no controller or view tests at all, which is how three screens shipped reading `HANDLE REQUEST`, and how
  * `GET /contacts` came to answer a bare `<div>` with no document around it.
  *
  * The two properties worth pinning are exactly those: every screen is a whole page to a browser and a `#screen`
  * fragment to htmx, and every screen renders without the relay - a phony phone pointed at a relay that is down must
  * still show what it knows, which is Flow 5 in docs/testing.md.
  *
  * The relay is configured to a port nothing listens on precisely so that a screen which quietly started calling out
  * would hang or fail here rather than pass by talking to whatever happened to be running.
  */
class PhonScreensSpec extends PlaySpec {

  // Its own port, because the File* adapters name their files after one - so this suite gets its own phone rather
  // than borrowing whichever one a developer left registered.
  private val port = 19100
  private val stores = List(
    "identity",
    "contacts",
    "contactrelinks",
    "secrets",
    "heldshares",
    "sharemetadata",
    "keyconflicts"
  ).map(name => File(s"./.devDBs/$name$port.ser"))
  private val relayFile = File(s"./.devDBs/relay$port.txt")

  private def freshPhone(): Application =
    File("./.devDBs").mkdirs()
    stores.foreach(_.delete())
    relayFile.delete()
    java.nio.file.Files.writeString(relayFile.toPath, "http://127.0.0.1:1")
    GuiceApplicationBuilder()
      .configure("play.http.router" -> "dev.Routes", "http.port" -> port)
      .build()

  private def withPhone(registered: Boolean)(check: Application => Unit): Unit =
    val app = freshPhone()
    try
      if registered then
        val result = route(
          app,
          FakeRequest(POST, "/phonyPhone/register").withFormUrlEncodedBody("pseudonym" -> "Alice").withCSRFToken
        ).get
        status(result) mustBe SEE_OTHER
      check(app)
    finally
      app.stop()
      stores.foreach(_.delete())
      relayFile.delete()

  // A contact is the prerequisite for a deposit, so these suites need one without a camera or a QR
  // scan: the manual entry path takes two keys and nothing else, which is all the deposit gate reads.
  private def addContact(app: Application, pseudonym: String, seed: Int): Unit =
    val result = route(
      app,
      FakeRequest(POST, "/phonyPhone/contacts")
        .withFormUrlEncodedBody(
          "pseudonym" -> pseudonym,
          "verifyKey" -> QrPayload.encodeKey(Array.fill(1952)(seed.toByte)),
          "encKey" -> QrPayload.encodeKey(Array.fill(1216)((seed + 1).toByte)),
          "verificationLevel" -> "High"
        )
        .withCSRFToken
    ).get
    status(result) mustBe SEE_OTHER

  private val screens = List(
    "/phonyPhone/distributed",
    "/phonyPhone/held",
    "/phonyPhone/requests",
    "/phonyPhone/contacts",
    "/phonyPhone/contacts/new",
    "/phonyPhone/deposit",
    "/phonyPhone/qr",
    "/phonyPhone/settings"
  )

  "Every phon screen" should {

    "answer a plain browser request with a whole document" in {
      withPhone(registered = true) { app =>
        for path <- screens do
          val result = route(app, FakeRequest(GET, path)).get
          withClue(s"$path: ") {
            status(result) mustBe OK
            contentType(result) mustBe Some("text/html")
            contentAsString(result) must include("<!doctype html>")
            contentAsString(result) must include("""<div id="screen"""")
          }
      }
    }

    "answer an htmx request with the screen fragment alone" in {
      withPhone(registered = true) { app =>
        for path <- screens do
          val result = route(app, FakeRequest(GET, path).withHeaders("HX-Request" -> "true")).get
          withClue(s"$path: ") {
            status(result) mustBe OK
            contentAsString(result) must include("""<div id="screen"""")
            contentAsString(result) must not include "<!doctype html>"
            contentAsString(result) must not include "<html"
          }
      }
    }

    "render without reaching a relay" in {
      // No timeout to assert on: the relay address points at a closed port, so anything that
      // called out would fail rather than answer, and these screens must not call out at all.
      withPhone(registered = true) { app =>
        for path <- screens do withClue(s"$path: ") { status(route(app, FakeRequest(GET, path)).get) mustBe OK }
      }
    }
  }

  "The document htmx runs inside" should {

    // Every mutating control in phon is an hx-post or an hx-delete, and none of them carries a hidden
    // token: they all rely on inheriting one header from the body. htmx 4 ships implicitInheritance
    // false, so the inheritance has to be asked for by name - and a bare hx-headers, which is what
    // htmx 2 wanted, leaves every button in the emulator failing CSRF while every screen still renders.
    "hand the CSRF token down to the controls that inherit it" in {
      withPhone(registered = true) { app =>
        val document = contentAsString(route(app, FakeRequest(GET, "/phonyPhone/distributed")).get)
        document must include("""hx-headers:inherited='{"Csrf-Token": """")
      }
    }
  }

  "Splitting a secret" should {

    // Splitting needs k of n with k at least 2, so one contact is as moot as none: the form used to be
    // offered anyway and then refuse the submission, which is a refusal the user could not have
    // predicted from what was on screen.
    "stay unoffered until there are two contacts to split among" in {
      withPhone(registered = true) { app =>
        contentAsString(route(app, FakeRequest(GET, "/phonyPhone/deposit")).get) must not include """name="label""""
        addContact(app, "Bob", 0x11)
        contentAsString(route(app, FakeRequest(GET, "/phonyPhone/deposit")).get) must not include """name="label""""
      }
    }

    "offer the form once a second contact exists" in {
      withPhone(registered = true) { app =>
        addContact(app, "Bob", 0x11)
        addContact(app, "Carol", 0x21)
        contentAsString(route(app, FakeRequest(GET, "/phonyPhone/deposit")).get) must include("""name="label"""")
      }
    }
  }

  "Keeping shares safe" should {

    // Same rule as the deposit form above: what cannot work is replaced by something that says why,
    // never left standing with nothing behind it. The empty state is that something, and the sort
    // row used to sit above it offering an order for a list of nothing. Android puts its chips
    // inside the non-empty branch of the tab for this reason.
    "offer no sort order while there is nothing to sort" in {
      withPhone(registered = true) { app =>
        // Both phases of the two-phase load: the local render that lands first, under its spinner,
        // and the synced one that replaces it and carries the empty state.
        val local = contentAsString(route(app, FakeRequest(GET, "/phonyPhone/held")).get)
        local must not include "?sort="

        val synced = contentAsString(route(app, FakeRequest(GET, "/phonyPhone/sync/held")).get)
        synced must include("No shares to keep safe yet")
        synced must not include "?sort="
      }
    }
  }

  "A date on screen" should {

    // Every date used to be `Instant.toString.take(10)`, an ISO prefix that reads the same to a German
    // reader as to an English one and matches neither app. docs/interaction.md fixes German as
    // dd.MM.yyyy; Settings is the one screen carrying a date on a phone with no contacts and no shares.
    "follow the reader's locale rather than ISO" in {
      withPhone(registered = true) { app =>
        def settings(language: String): String =
          contentAsString(
            route(app, FakeRequest(GET, "/phonyPhone/settings").withHeaders("Accept-Language" -> language)).get
          )

        settings("de") must include regex ("""\d{2}\.\d{2}\.\d{4}""")
        settings("de") must not include regex("""\d{4}-\d{2}-\d{2}""")
        settings("en") must not include regex("""\d{4}-\d{2}-\d{2}""")
      }
    }
  }

  "The settings screen" should {

    // The apps link four pages on www.deposplit.com, each labelled with the page's own title. phon links the same pages
    // on this server, so following each link must land on a page titled as the link says, in either language.
    "link the four pages the apps link to, each titled as its label says" in {
      withPhone(registered = true) { app =>
        val link = """<a href="([^"]+)"\s+target="_blank" rel="noopener">([^<]+)</a>""".r
        for (language, labels) <- List(
            "en" -> List("Support", "Privacy Policy", "Terms of Service", "Imprint"),
            "de" -> List("Support", "Datenschutzerklärung", "Nutzungsbedingungen", "Impressum")
          )
        do
          val settings = contentAsString(
            route(app, FakeRequest(GET, "/phonyPhone/settings").withHeaders("Accept-Language" -> language)).get
          )
          val links = link.findAllMatchIn(settings).map(m => m.group(1) -> m.group(2).trim).toList
          links.map(_._2) mustBe labels
          for (href, label) <- links do
            withClue(s"$language $href: ") {
              val page = route(app, FakeRequest(GET, href).withHeaders("Accept-Language" -> language)).get
              status(page) mustBe OK
              contentAsString(page) must include(s"<title>$label")
            }
      }
    }
  }

  "A phone with no identity yet" should {

    "show the sign-in gate instead of any screen it is asked for" in {
      withPhone(registered = false) { app =>
        for path <- screens do
          val result = route(app, FakeRequest(GET, path)).get
          withClue(s"$path: ") {
            status(result) mustBe OK
            contentAsString(result) must include("""name="pseudonym"""")
            contentAsString(result) must not include """<div id="screen""""
          }
      }
    }

    // The cheapest possible check that phon is mounted at all, and the one PhonRoutingSpec leans on:
    // before registration the root answers the gate itself rather than redirecting to a tab, so a 200
    // here needs no session and no identity.
    "still answer 200 at the root" in {
      withPhone(registered = false) { app =>
        status(route(app, FakeRequest(GET, "/phonyPhone")).get) mustBe OK
      }
    }
  }

  "Registering" should {

    "name the phone and land on the distributed tab" in {
      withPhone(registered = true) { app =>
        contentAsString(route(app, FakeRequest(GET, "/phonyPhone/distributed")).get) must include("Alice")
      }
    }

    // The root is a redirect once there is an identity, so that a bookmark on it lands on a tab
    // rather than on a shell with no tab selected. Before registration it still answers the gate.
    "send a registered phone from the root to that tab" in {
      withPhone(registered = true) { app =>
        val result = route(app, FakeRequest(GET, "/phonyPhone")).get
        status(result) mustBe TEMPORARY_REDIRECT
        redirectLocation(result) mustBe Some("/phonyPhone/distributed")
      }
    }
  }

  "A relay" should {

    def saveRelay(app: Application, typed: String) =
      route(
        app,
        FakeRequest(POST, "/phonyPhone/settings/relay").withFormUrlEncodedBody("relayBaseUrl" -> typed).withCSRFToken
      ).get

    // Nothing else stands between the settings form and the file, and this phone's QR code hands out what is in it.
    "be refused as the default when it is not an http URL, keeping the one there was" in {
      withPhone(registered = true) { app =>
        contentAsString(saveRelay(app, "172.22.114.13:9000")) must include("is-invalid")
        java.nio.file.Files.readString(relayFile.toPath) mustBe "http://127.0.0.1:1"
      }
    }

    "be stored as the default without its trailing slash" in {
      withPhone(registered = true) { app =>
        contentAsString(saveRelay(app, " http://127.0.0.1:2/ ")) must not include "is-invalid"
        java.nio.file.Files.readString(relayFile.toPath) mustBe "http://127.0.0.1:2"
      }
    }

    // A contact's relay is the hexagon's to refuse, and the add screen says what it said.
    "be refused on a contact when it is not an http URL" in {
      withPhone(registered = true) { app =>
        val result = route(
          app,
          FakeRequest(POST, "/phonyPhone/contacts")
            .withFormUrlEncodedBody(
              "pseudonym" -> "Bob",
              "verifyKey" -> QrPayload.encodeKey(Array.fill(1952)(1.toByte)),
              "encKey" -> QrPayload.encodeKey(Array.fill(1216)(2.toByte)),
              "verificationLevel" -> "High",
              "relayBaseUrl" -> "172.22.114.13:9000"
            )
            .withCSRFToken
        ).get
        status(result) mustBe BAD_REQUEST
        contentAsString(result) must include("A relay must be an http:// or https:// address")
        contentAsString(route(app, FakeRequest(GET, "/phonyPhone/contacts")).get) must not include "Bob"
      }
    }
  }
}
