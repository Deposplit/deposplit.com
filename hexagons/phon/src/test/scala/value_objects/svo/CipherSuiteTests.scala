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

package value_objects.svo

class CipherSuiteTests extends munit.FunSuite:

  test("wireValue round-trips through fromWire") {
    CipherSuite.values.foreach(suite => assertEquals(CipherSuite.fromWire(suite.wireValue), Some(suite)))
  }

  test("fromWire returns None for an unknown value") {
    assertEquals(CipherSuite.fromWire("made-up-suite"), None)
  }

  test("fromWire does not know the retired Curve25519 suite") {
    assertEquals(CipherSuite.fromWire("ed25519+x25519-v1"), None)
  }

  test("current is the mldsa65+xwing-v1 suite with the key lengths of ML-DSA-65 and X-Wing") {
    assertEquals(CipherSuite.current.wireValue, "mldsa65+xwing-v1")
    assertEquals(CipherSuite.current.verifyKeyLength, 1952)
    assertEquals(CipherSuite.current.encKeyLength, 1216)
  }
