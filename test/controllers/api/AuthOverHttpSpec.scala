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

import org.scalatestplus.play.*
import org.scalatestplus.play.guice.*

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers

/** The auth headers through a real server and socket. A `FakeRequest` never meets the HTTP parser, which is where a
  * header that is too long would be refused: ML-DSA-65 makes the key 2,603 characters and the signature 4,412, against
  * Play's limit of 8 KiB per value.
  */
class AuthOverHttpSpec extends PlaySpec with GuiceOneServerPerSuite:

  "The HTTP server" should {

    "let full-size auth headers through to a request it then accepts" in {
      val signer = new RequestSigner()
      val path = "/share-requests?role=sender"
      val headers = signer.authHeaders("GET", path)
      headers.toMap.apply("X-Deposplit-Verify-Key").length mustBe 2603
      headers.toMap.apply("X-Deposplit-Signature").length mustBe 4412

      val request = headers
        .foldLeft(HttpRequest.newBuilder(URI.create(s"http://localhost:$port$path"))) { case (builder, (name, value)) =>
          builder.header(name, value)
        }
        .build()
      val response = HttpClient.newHttpClient().send(request, BodyHandlers.ofString())
      response.statusCode mustBe 200
      response.body mustBe "[]"
    }
  }
