/*******************************************************************************
 * Copyright 2021-2026 Amit Kumar Mondal
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.  You may obtain a copy
 * of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.  See the
 * License for the specific language governing permissions and limitations under
 * the License.
 ******************************************************************************/
package com.osgifx.console.agent.rpc;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.Test;

public class UnsafeDataInputTest {

    @Test
    public void testRoundTripPrimitivesStringsAndBytes() throws IOException {
        try (UnsafeDataOutput out = new UnsafeDataOutput(64)) {
            out.writeByte((byte) 0x7A);
            out.writeShort((short) -12345);
            out.writeInt(0x12345678);
            out.writeLong(-98765432101234L);
            out.writeFloat(3.25f);
            out.writeDouble(-42.125d);
            out.writeBoolean(true);
            out.writeBoolean(false);
            out.writeBytes(new byte[] { 1, 2, 3, 4 });
            out.writeBytes(new byte[0]);
            out.writeBytes(null);
            out.writeString("hello-osgifx");
            out.writeString("OSGi.fx — München 🚀");
            out.writeString("");
            out.writeString(null);

            byte[] encoded = out.toByteArray();
            try (UnsafeDataInput in = new UnsafeDataInput(encoded)) {
                assertEquals((byte) 0x7A, in.readByte());
                assertEquals((short) -12345, in.readShort());
                assertEquals(0x12345678, in.readInt());
                assertEquals(-98765432101234L, in.readLong());
                assertEquals(3.25f, in.readFloat());
                assertEquals(-42.125d, in.readDouble());
                assertTrue(in.readBoolean());
                assertFalse(in.readBoolean());
                assertArrayEquals(new byte[] { 1, 2, 3, 4 }, in.readBytes());
                assertArrayEquals(new byte[0], in.readBytes());
                assertNull(in.readBytes());
                assertEquals("hello-osgifx", in.readString());
                assertEquals("OSGi.fx — München 🚀", in.readString());
                assertEquals("", in.readString());
                assertNull(in.readString());
                assertThrows(IndexOutOfBoundsException.class, in::readByte);
            }
        }
    }

    @Test
    public void testConstructorRejectsNullAndOutOfBoundsSlices() {
        assertThrows(NullPointerException.class, () -> new UnsafeDataInput(null));
        assertThrows(NullPointerException.class, () -> new UnsafeDataInput(null, 0, 0));

        byte[] buf = new byte[8];
        assertThrows(IndexOutOfBoundsException.class, () -> new UnsafeDataInput(buf, -1, 4));
        assertThrows(IndexOutOfBoundsException.class, () -> new UnsafeDataInput(buf, 2, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> new UnsafeDataInput(buf, 5, 4));
        assertThrows(IndexOutOfBoundsException.class, () -> new UnsafeDataInput(buf, 4, Integer.MAX_VALUE));
    }

    @Test
    public void testPrimitiveReadsRejectTruncatedInput() throws IOException {
        try (UnsafeDataInput in = new UnsafeDataInput(new byte[] { 1, 2, 3 })) {
            assertThrows(IndexOutOfBoundsException.class, in::readInt);
        }
        try (UnsafeDataInput in = new UnsafeDataInput(new byte[] { 1 })) {
            assertThrows(IndexOutOfBoundsException.class, in::readShort);
        }
        try (UnsafeDataInput in = new UnsafeDataInput(new byte[] { 1, 2, 3, 4, 5, 6, 7 })) {
            assertThrows(IndexOutOfBoundsException.class, in::readLong);
        }
    }

    @Test
    public void testReadBytesAndStringRejectOversizedAndNegativeLengths() throws IOException {
        try (UnsafeDataOutput out = new UnsafeDataOutput(16)) {
            out.writeInt(Integer.MAX_VALUE);
            try (UnsafeDataInput in = new UnsafeDataInput(out.toByteArray())) {
                assertThrows(IndexOutOfBoundsException.class, in::readBytes);
            }
            try (UnsafeDataInput in = new UnsafeDataInput(out.toByteArray())) {
                assertThrows(IndexOutOfBoundsException.class, in::readString);
            }
        }

        try (UnsafeDataOutput out = new UnsafeDataOutput(16)) {
            out.writeInt(-5);
            try (UnsafeDataInput in = new UnsafeDataInput(out.toByteArray())) {
                assertThrows(IllegalArgumentException.class, in::readBytes);
            }
            try (UnsafeDataInput in = new UnsafeDataInput(out.toByteArray())) {
                assertThrows(IllegalArgumentException.class, in::readString);
            }
        }
    }

    @Test
    public void testReadFullyValidatesDestinationAndSourceBounds() throws IOException {
        try (UnsafeDataInput in = new UnsafeDataInput(new byte[] { 10, 20, 30 })) {
            assertThrows(NullPointerException.class, () -> in.readFully(null, 0, 1));
            assertThrows(IndexOutOfBoundsException.class, () -> in.readFully(new byte[2], -1, 1));
            assertThrows(IndexOutOfBoundsException.class, () -> in.readFully(new byte[2], 1, 2));
            assertThrows(IOException.class, () -> in.readFully(new byte[4]));

            byte[] dest = new byte[3];
            in.readFully(dest);
            assertArrayEquals(new byte[] { 10, 20, 30 }, dest);
        }
    }

    @Test
    public void testPureJavaFallbackHelpersMatchNativeEndianRoundTrip() {
        byte[] buf = new byte[32];
        UnsafeMemory.fallbackPutByte(buf, 0, (byte) -42);
        UnsafeMemory.fallbackPutShort(buf, 2, (short) 0x5678);
        UnsafeMemory.fallbackPutInt(buf, 4, 0xCAFEBABE);
        UnsafeMemory.fallbackPutLong(buf, 8, 0x0102030405060708L);

        assertEquals((byte) -42, UnsafeMemory.fallbackGetByte(buf, 0));
        assertEquals((short) 0x5678, UnsafeMemory.fallbackGetShort(buf, 2));
        assertEquals(0xCAFEBABE, UnsafeMemory.fallbackGetInt(buf, 4));
        assertEquals(0x0102030405060708L, UnsafeMemory.fallbackGetLong(buf, 8));

        byte[] copy = new byte[16];
        UnsafeMemory.fallbackCopyMemory(buf, 0, copy, 0, 16);
        assertEquals(0x0102030405060708L, UnsafeMemory.fallbackGetLong(copy, 8));
    }
}
