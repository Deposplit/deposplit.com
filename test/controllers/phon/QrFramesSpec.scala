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

import org.scalatestplus.play.PlaySpec

import java.security.MessageDigest
import java.util.HexFormat

class QrFramesSpec extends PlaySpec:

  // The same payload and digest are checked into Android's QrFramesTest.kt and iOS's QrFramesTests.swift, so all three
  // split a payload into the very same frames.
  private val vectorPayload =
    "{\"v\":1,\"pseudonym\":\"Zoë 🔑\",\"filler\":\"" + (0 until 1200).map(i => ('a' + i % 26).toChar).mkString + "\"}"
  private val vectorFramesSha256 = "bf30d6ee5e6dd218cb0b1d0d3bf55481fe950d35328b1698f83a6c63257deb1e"

  "A payload" should {

    "split into the same frames as on Android and iOS" in {
      val frames = QrFrames.split(vectorPayload)
      frames.size mustBe 3
      val digest = MessageDigest.getInstance("SHA-256").digest(frames.mkString("\n").getBytes("UTF-8"))
      HexFormat.of.formatHex(digest) mustBe vectorFramesSha256
    }

    "still say the same once its frames are put back together" in {
      val payload =
        QrPayload("Zoë 🔑", Array.fill(1952)(1.toByte), Array.fill(1216)(2.toByte), Some("http://localhost:9001"))
      val frames = QrFrames.split(QrPayload.encode(payload))
      frames.foreach(_.length must be <= 540)
      QrPayload.decode(frames.map(_.split(":", 4).last).mkString) mustBe payload
    }
  }
