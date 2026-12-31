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

import java.security.MessageDigest
import java.util.HexFormat

/** A contact payload spread over several QR codes shown one after the other in a loop.
  *
  * Post-quantum keys make the payload about 4.4 KB, and a single QR code holds 2,953 bytes at the very most. A frame is
  * `deposplit:<index>/<count>:<id>:<data>`: the index counts from 1, and the id is the first 8 bytes of the whole
  * payload's SHA-256 in hex, so frames of two payloads cannot be mixed and a complete sequence can be checked.
  *
  * Android's `QrFrames.kt` and iOS's `QrFrames.swift` must split a payload into the very same frames. They also put
  * them back together, which phon does not: it has no camera, and takes the whole payload as one paste.
  */
object QrFrames:

  /** How long a frame stays on screen. Four changes a second are at most two flashes, below the three that WCAG allows,
    * so speeding this up is limited to 167 ms.
    */
  val FrameMillis = 250

  private val MaxDataChars = 500

  def split(json: String): Seq[String] =
    val text = escapeNonAscii(json)
    val id = HexFormat.of.formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes("UTF-8")).take(8))
    // Even lengths rather than a short last frame, so every code has the same number of modules.
    val chunks = text.grouped(ceilDiv(text.length, ceilDiv(text.length, MaxDataChars))).toSeq
    chunks.zipWithIndex.map((data, i) => s"deposplit:${i + 1}/${chunks.size}:$id:$data")

  /** JSON allows any character of a string to be written as a `u` escape, so this changes nothing about what the
    * payload says. It keeps every frame plain ASCII: a pseudonym cannot be cut in the middle of a character, and no
    * scanner has to guess an encoding.
    */
  private def escapeNonAscii(json: String): String =
    json.flatMap(c => if c < 0x80 then c.toString else f"\\u${c.toInt}%04x")

  private def ceilDiv(a: Int, b: Int): Int = (a + b - 1) / b
