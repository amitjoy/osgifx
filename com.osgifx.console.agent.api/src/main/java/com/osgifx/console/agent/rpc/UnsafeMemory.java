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

import java.lang.invoke.CallSite;
import java.lang.invoke.LambdaMetafactory;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.nio.ByteOrder;

/**
 * Provides low-level memory operations using Unsafe for fast RPC serialization.
 *
 * @since 11.0
 */
public final class UnsafeMemory {

    @FunctionalInterface
    public interface GetByte {
        byte get(Object o, long offset);
    }

    @FunctionalInterface
    public interface PutByte {
        void put(Object o, long offset, byte x);
    }

    @FunctionalInterface
    public interface GetShort {
        short get(Object o, long offset);
    }

    @FunctionalInterface
    public interface PutShort {
        void put(Object o, long offset, short x);
    }

    @FunctionalInterface
    public interface GetInt {
        int get(Object o, long offset);
    }

    @FunctionalInterface
    public interface PutInt {
        void put(Object o, long offset, int x);
    }

    @FunctionalInterface
    public interface GetLong {
        long get(Object o, long offset);
    }

    @FunctionalInterface
    public interface PutLong {
        void put(Object o, long offset, long x);
    }

    @FunctionalInterface
    public interface CopyMemory {
        void copy(Object srcBase, long srcOffset, Object destBase, long destOffset, long bytes);
    }

    @FunctionalInterface
    public interface ArrayBaseOffset {
        int offset(Class<?> c);
    }

    @FunctionalInterface
    public interface ObjectFieldOffset {
        long offset(Field f);
    }

    private static final boolean           IS_BIG_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.BIG_ENDIAN;
    private static final boolean           UNSAFE_AVAILABLE;
    private static final GetByte           GET_BYTE;
    private static final PutByte           PUT_BYTE;
    private static final GetShort          GET_SHORT;
    private static final PutShort          PUT_SHORT;
    private static final GetInt            GET_INT;
    private static final PutInt            PUT_INT;
    private static final GetLong           GET_LONG;
    private static final PutLong           PUT_LONG;
    private static final CopyMemory        COPY_MEMORY;
    private static final ArrayBaseOffset   ARRAY_BASE_OFFSET;
    private static final ObjectFieldOffset OBJECT_FIELD_OFFSET;

    public static final int ARRAY_BYTE_BASE_OFFSET;

    static {
        GetByte           getByte           = UnsafeMemory::fallbackGetByte;
        PutByte           putByte           = UnsafeMemory::fallbackPutByte;
        GetShort          getShort          = UnsafeMemory::fallbackGetShort;
        PutShort          putShort          = UnsafeMemory::fallbackPutShort;
        GetInt            getInt            = UnsafeMemory::fallbackGetInt;
        PutInt            putInt            = UnsafeMemory::fallbackPutInt;
        GetLong           getLong           = UnsafeMemory::fallbackGetLong;
        PutLong           putLong           = UnsafeMemory::fallbackPutLong;
        CopyMemory        copyMemory        = UnsafeMemory::fallbackCopyMemory;
        ArrayBaseOffset   arrayBaseOffset   = c -> 0;
        ObjectFieldOffset objectFieldOffset = f -> {
            throw new UnsupportedOperationException("objectFieldOffset requires sun.misc.Unsafe");
        };
        int     byteBaseOffset  = 0;
        boolean unsafeAvailable = false;

        try {
            Class<?> unsafeClass = null;
            try {
                unsafeClass = Class.forName("sun.misc.Unsafe");
            } catch (ClassNotFoundException e) {
                unsafeClass = Class.forName("sun.misc.Unsafe", true, null);
            }
            Field f = unsafeClass.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            Object unsafe = f.get(null);

            MethodHandles.Lookup lookup = MethodHandles.lookup();

            getByte           = create(lookup, unsafeClass, unsafe, "getByte", GetByte.class, byte.class, Object.class,
                    long.class);
            putByte           = create(lookup, unsafeClass, unsafe, "putByte", PutByte.class, void.class, Object.class,
                    long.class, byte.class);
            getShort          = create(lookup, unsafeClass, unsafe, "getShort", GetShort.class, short.class,
                    Object.class, long.class);
            putShort          = create(lookup, unsafeClass, unsafe, "putShort", PutShort.class, void.class,
                    Object.class, long.class, short.class);
            getInt            = create(lookup, unsafeClass, unsafe, "getInt", GetInt.class, int.class, Object.class,
                    long.class);
            putInt            = create(lookup, unsafeClass, unsafe, "putInt", PutInt.class, void.class, Object.class,
                    long.class, int.class);
            getLong           = create(lookup, unsafeClass, unsafe, "getLong", GetLong.class, long.class, Object.class,
                    long.class);
            putLong           = create(lookup, unsafeClass, unsafe, "putLong", PutLong.class, void.class, Object.class,
                    long.class, long.class);
            copyMemory        = create(lookup, unsafeClass, unsafe, "copyMemory", CopyMemory.class, void.class,
                    Object.class, long.class, Object.class, long.class, long.class);
            arrayBaseOffset   = create(lookup, unsafeClass, unsafe, "arrayBaseOffset", ArrayBaseOffset.class, int.class,
                    Class.class);
            objectFieldOffset = create(lookup, unsafeClass, unsafe, "objectFieldOffset", ObjectFieldOffset.class,
                    long.class, Field.class);

            byteBaseOffset  = arrayBaseOffset.offset(byte[].class);
            unsafeAvailable = true;
        } catch (Throwable t) {
            // Gracefully fall back to pure-Java byte-array access when sun.misc.Unsafe is restricted or absent
        }

        GET_BYTE               = getByte;
        PUT_BYTE               = putByte;
        GET_SHORT              = getShort;
        PUT_SHORT              = putShort;
        GET_INT                = getInt;
        PUT_INT                = putInt;
        GET_LONG               = getLong;
        PUT_LONG               = putLong;
        COPY_MEMORY            = copyMemory;
        ARRAY_BASE_OFFSET      = arrayBaseOffset;
        OBJECT_FIELD_OFFSET    = objectFieldOffset;
        ARRAY_BYTE_BASE_OFFSET = byteBaseOffset;
        UNSAFE_AVAILABLE       = unsafeAvailable;
    }

    static boolean isNativeUnsafeAvailable() {
        return UNSAFE_AVAILABLE;
    }

    static byte fallbackGetByte(Object o, long offset) {
        return ((byte[]) o)[(int) offset];
    }

    static void fallbackPutByte(Object o, long offset, byte x) {
        ((byte[]) o)[(int) offset] = x;
    }

    static short fallbackGetShort(Object o, long offset) {
        byte[] b   = (byte[]) o;
        int    idx = (int) offset;
        if (IS_BIG_ENDIAN) {
            return (short) (((b[idx] & 0xFF) << 8) | (b[idx + 1] & 0xFF));
        }
        return (short) ((b[idx] & 0xFF) | ((b[idx + 1] & 0xFF) << 8));
    }

    static void fallbackPutShort(Object o, long offset, short x) {
        byte[] b   = (byte[]) o;
        int    idx = (int) offset;
        if (IS_BIG_ENDIAN) {
            b[idx]     = (byte) (x >>> 8);
            b[idx + 1] = (byte) x;
        } else {
            b[idx]     = (byte) x;
            b[idx + 1] = (byte) (x >>> 8);
        }
    }

    static int fallbackGetInt(Object o, long offset) {
        byte[] b   = (byte[]) o;
        int    idx = (int) offset;
        if (IS_BIG_ENDIAN) {
            return ((b[idx] & 0xFF) << 24) | ((b[idx + 1] & 0xFF) << 16) | ((b[idx + 2] & 0xFF) << 8)
                    | (b[idx + 3] & 0xFF);
        }
        return (b[idx] & 0xFF) | ((b[idx + 1] & 0xFF) << 8) | ((b[idx + 2] & 0xFF) << 16)
                | ((b[idx + 3] & 0xFF) << 24);
    }

    static void fallbackPutInt(Object o, long offset, int x) {
        byte[] b   = (byte[]) o;
        int    idx = (int) offset;
        if (IS_BIG_ENDIAN) {
            b[idx]     = (byte) (x >>> 24);
            b[idx + 1] = (byte) (x >>> 16);
            b[idx + 2] = (byte) (x >>> 8);
            b[idx + 3] = (byte) x;
        } else {
            b[idx]     = (byte) x;
            b[idx + 1] = (byte) (x >>> 8);
            b[idx + 2] = (byte) (x >>> 16);
            b[idx + 3] = (byte) (x >>> 24);
        }
    }

    static long fallbackGetLong(Object o, long offset) {
        byte[] b   = (byte[]) o;
        int    idx = (int) offset;
        if (IS_BIG_ENDIAN) {
            return ((long) (b[idx] & 0xFF) << 56) | ((long) (b[idx + 1] & 0xFF) << 48)
                    | ((long) (b[idx + 2] & 0xFF) << 40) | ((long) (b[idx + 3] & 0xFF) << 32)
                    | ((long) (b[idx + 4] & 0xFF) << 24) | ((long) (b[idx + 5] & 0xFF) << 16)
                    | ((long) (b[idx + 6] & 0xFF) << 8) | ((long) b[idx + 7] & 0xFF);
        }
        return ((long) b[idx] & 0xFF) | ((long) (b[idx + 1] & 0xFF) << 8) | ((long) (b[idx + 2] & 0xFF) << 16)
                | ((long) (b[idx + 3] & 0xFF) << 24) | ((long) (b[idx + 4] & 0xFF) << 32)
                | ((long) (b[idx + 5] & 0xFF) << 40) | ((long) (b[idx + 6] & 0xFF) << 48)
                | ((long) (b[idx + 7] & 0xFF) << 56);
    }

    static void fallbackPutLong(Object o, long offset, long x) {
        byte[] b   = (byte[]) o;
        int    idx = (int) offset;
        if (IS_BIG_ENDIAN) {
            b[idx]     = (byte) (x >>> 56);
            b[idx + 1] = (byte) (x >>> 48);
            b[idx + 2] = (byte) (x >>> 40);
            b[idx + 3] = (byte) (x >>> 32);
            b[idx + 4] = (byte) (x >>> 24);
            b[idx + 5] = (byte) (x >>> 16);
            b[idx + 6] = (byte) (x >>> 8);
            b[idx + 7] = (byte) x;
        } else {
            b[idx]     = (byte) x;
            b[idx + 1] = (byte) (x >>> 8);
            b[idx + 2] = (byte) (x >>> 16);
            b[idx + 3] = (byte) (x >>> 24);
            b[idx + 4] = (byte) (x >>> 32);
            b[idx + 5] = (byte) (x >>> 40);
            b[idx + 6] = (byte) (x >>> 48);
            b[idx + 7] = (byte) (x >>> 56);
        }
    }

    static void fallbackCopyMemory(Object srcBase, long srcOffset, Object destBase, long destOffset, long bytes) {
        System.arraycopy(srcBase, (int) srcOffset, destBase, (int) destOffset, (int) bytes);
    }

    private static <T> T create(MethodHandles.Lookup lookup,
                                Class<?> unsafeClass,
                                Object unsafeInstance,
                                String methodName,
                                Class<T> interfaceClass,
                                Class<?> retType,
                                Class<?>... pTypes) throws Throwable {
        MethodType   mt          = MethodType.methodType(retType, pTypes);
        MethodHandle mh          = lookup.findVirtual(unsafeClass, methodName, mt);
        MethodType   factoryType = MethodType.methodType(interfaceClass, unsafeClass);

        CallSite site = LambdaMetafactory.metafactory(lookup, interfaceClass.getMethods()[0].getName(), factoryType, mt,
                mh, mt);
        return (T) site.getTarget().invoke(unsafeInstance);
    }

    public static byte getByte(Object o, long offset) {
        return GET_BYTE.get(o, offset);
    }

    public static void putByte(Object o, long offset, byte x) {
        PUT_BYTE.put(o, offset, x);
    }

    public static short getShort(Object o, long offset) {
        return GET_SHORT.get(o, offset);
    }

    public static void putShort(Object o, long offset, short x) {
        PUT_SHORT.put(o, offset, x);
    }

    public static int getInt(Object o, long offset) {
        return GET_INT.get(o, offset);
    }

    public static void putInt(Object o, long offset, int x) {
        PUT_INT.put(o, offset, x);
    }

    public static long getLong(Object o, long offset) {
        return GET_LONG.get(o, offset);
    }

    public static void putLong(Object o, long offset, long x) {
        PUT_LONG.put(o, offset, x);
    }

    public static void copyMemory(Object srcBase, long srcOffset, Object destBase, long destOffset, long bytes) {
        COPY_MEMORY.copy(srcBase, srcOffset, destBase, destOffset, bytes);
    }

    public static int arrayBaseOffset(Class<?> c) {
        return ARRAY_BASE_OFFSET.offset(c);
    }

    public static long objectFieldOffset(Field f) {
        return OBJECT_FIELD_OFFSET.offset(f);
    }
}
