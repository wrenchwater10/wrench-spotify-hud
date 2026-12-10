package com.wrench.spotifyhud.spotify;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.LongByReference;
import com.sun.jna.ptr.PointerByReference;

/**
 * The thin WinRT layer: activation, HSTRING handling and raw COM vtable dispatch.
 *
 * <p>Every slot number below counts from 0 = QueryInterface, 1 = AddRef, 2 = Release, 3..5 =
 * IInspectable, so the first method of an interface is slot 6.
 *
 * <p>Must only be used on the thread that called {@link #roInitialize()}.
 */
final class WinRt {

	static final int S_OK = 0;
	static final int S_FALSE = 1;
	static final int RPC_E_CHANGED_MODE = 0x80010106;

	private static final long METHOD_TIMEOUT_NANOS = 4_000_000_000L;
	private static final long ASYNC_POLL_MILLIS = 10L;
	private static final int ALT_CONVENTION = 63;
	private static final long WINDOWS_EPOCH_TICKS = 116_444_736_000_000_000L;

	private static final NativeLibrary COMBASE = NativeLibrary.getInstance("combase");

	private static final Function RO_INITIALIZE = COMBASE.getFunction("RoInitialize");
	private static final Function RO_UNINITIALIZE = COMBASE.getFunction("RoUninitialize");
	private static final Function RO_GET_ACTIVATION_FACTORY = COMBASE.getFunction("RoGetActivationFactory");
	private static final Function WINDOWS_CREATE_STRING = COMBASE.getFunction("WindowsCreateString");
	private static final Function WINDOWS_GET_STRING_RAW_BUFFER = COMBASE.getFunction("WindowsGetStringRawBuffer");
	private static final Function WINDOWS_DELETE_STRING = COMBASE.getFunction("WindowsDeleteString");

	static final Memory IID_ASYNC_INFO = guid("00000036-0000-0000-C000-000000000046");
	static final Memory IID_SESSION_MANAGER_STATICS = guid("2050C4EE-11A0-57DE-AED7-C97C70338245");

	/** Windows.Storage.Streams.IRandomAccessStream. */
	private static final Memory IID_RANDOM_ACCESS_STREAM = guid("905A0FE1-BC53-11DF-8C49-001E4FC686DA");

	/** Windows.Storage.Streams.IInputStream. */
	private static final Memory IID_INPUT_STREAM = guid("905A0FE2-BC53-11DF-8C49-001E4FC686DA");

	/** Windows.Storage.Streams.IBufferByteAccess, the raw bytes behind an IBuffer. */
	private static final Memory IID_BUFFER_BYTE_ACCESS = guid("905A0FEF-BC53-11DF-8C49-001E4FC686DA");

	/** Windows.Storage.Streams.IBufferFactory. */
	private static final Memory IID_BUFFER_FACTORY = guid("71AF914D-C10F-484B-BC50-14BC623B3A27");

	static long nowTicks() {
		return System.currentTimeMillis() * 10_000L + WINDOWS_EPOCH_TICKS;
	}

	/** Builds a 16 byte GUID in native byte order. */
	private static Memory guid(String text) {
		String clean = text.replace("{", "").replace("}", "");
		String[] parts = clean.split("-");

		if (parts.length != 5) {
			throw new IllegalArgumentException("bad GUID: " + text);
		}

		Memory memory = new Memory(16);
		memory.setInt(0L, (int) Long.parseLong(parts[0], 16));
		memory.setShort(4L, (short) Integer.parseInt(parts[1], 16));
		memory.setShort(6L, (short) Integer.parseInt(parts[2], 16));

		for (int index = 0; index < 2; index++) {
			memory.setByte(8 + index, (byte) Integer.parseInt(parts[3].substring(index * 2, index * 2 + 2), 16));
		}
		for (int index = 0; index < 6; index++) {
			memory.setByte(10 + index, (byte) Integer.parseInt(parts[4].substring(index * 2, index * 2 + 2), 16));
		}

		return memory;
	}

	static boolean roInitialize() {
		int result = RO_INITIALIZE.invokeInt(new Object[] { 1 });
		return result == S_OK || result == S_FALSE || result == RPC_E_CHANGED_MODE;
	}

	static void roUninitialize() {
		RO_UNINITIALIZE.invokeInt(new Object[0]);
	}

	private static Function method(Pointer receiver, int slot) {
		return Function.getFunction(receiver.getPointer(0).getPointer(slot * (long) Native.POINTER_SIZE),
				ALT_CONVENTION);
	}

	/** Calls {@code slot} on {@code receiver} and returns the HRESULT. */
	static int call(Pointer receiver, int slot, Object... args) {
		Object[] all = new Object[args.length + 1];
		all[0] = receiver;
		System.arraycopy(args, 0, all, 1, args.length);
		return method(receiver, slot).invokeInt(all);
	}

	static void release(Pointer pointer) {
		if (pointer == null || Pointer.nativeValue(pointer) == 0L) {
			return;
		}

		call(pointer, 2);
	}

	private static Pointer createString(String value) {
		PointerByReference out = new PointerByReference();
		int result = WINDOWS_CREATE_STRING.invokeInt(new Object[] { new WString(value), value.length(), out });

		if (result < 0 || out.getValue() == null) {
			throw new WinRtException("WindowsCreateString failed (0x%08X)".formatted(result));
		}

		return out.getValue();
	}

	/**
	 * Reads and frees a HSTRING. Returns null when the string is longer than {@code maxChars}, so
	 * oversized values are rejected instead of silently cut.
	 */
	private static String takeString(Pointer value, int maxChars) {
		if (value == null || Pointer.nativeValue(value) == 0L) {
			return null;
		}

		try {
			IntByReference length = new IntByReference();
			Pointer buffer = WINDOWS_GET_STRING_RAW_BUFFER.invokePointer(new Object[] { value, length });
			int chars = length.getValue();

			if (chars > maxChars) {
				return null;
			}
			if (chars <= 0 || buffer == null) {
				return "";
			}

			return buffer.getWideString(0);
		} finally {
			WINDOWS_DELETE_STRING.invokeInt(new Object[] { value });
		}
	}

	/** Reads a HSTRING property through a COM getter. */
	static String stringProperty(Pointer receiver, int slot, int maxChars) {
		PointerByReference out = new PointerByReference();
		if (call(receiver, slot, out) < 0) {
			return null;
		}

		return takeString(out.getValue(), maxChars);
	}

	static Long longProperty(Pointer receiver, int slot) {
		LongByReference out = new LongByReference();
		if (call(receiver, slot, out) < 0) {
			return null;
		}

		return out.getValue();
	}

	static Integer intProperty(Pointer receiver, int slot) {
		IntByReference out = new IntByReference();
		if (call(receiver, slot, out) < 0) {
			return null;
		}

		return out.getValue();
	}

	/** Reads an object property through a COM getter, for interfaces like IRandomAccessStreamReference. */
	static Pointer objectProperty(Pointer receiver, int slot) {
		PointerByReference out = new PointerByReference();
		if (call(receiver, slot, out) < 0) {
			return null;
		}

		return out.getValue();
	}

	static Pointer activationFactory(String classId, Memory iid) {
		Pointer name = createString(classId);

		try {
			PointerByReference out = new PointerByReference();
			if (RO_GET_ACTIVATION_FACTORY.invokeInt(new Object[] { name, iid, out }) < 0) {
				return null;
			}

			return out.getValue();
		} finally {
			WINDOWS_DELETE_STRING.invokeInt(new Object[] { name });
		}
	}

	/**
	 * Waits for an IAsyncOperation and returns its result, polling IAsyncInfo.Status every 10 ms.
	 */
	static Pointer await(Pointer operation) {
		long deadline = System.nanoTime() + METHOD_TIMEOUT_NANOS;
		PointerByReference asyncInfoRef = new PointerByReference();

		if (call(operation, 0, IID_ASYNC_INFO, asyncInfoRef) < 0) {
			return null;
		}

		Pointer asyncInfo = asyncInfoRef.getValue();
		if (asyncInfo == null) {
			return null;
		}

		try {
			while (System.nanoTime() < deadline) {
				Integer status = intProperty(asyncInfo, 7);

				if (status != null && status == 1) {
					return results(operation);
				}
				if (status != null && status == 2) {
					return null;
				}
				if (status != null && status == 3) {
					Integer code = intProperty(asyncInfo, 8);
					throw new WinRtException("WinRT operation failed (0x%08X)".formatted(code == null ? 0 : code));
				}

				Thread.sleep(ASYNC_POLL_MILLIS);
			}

			throw new WinRtException("WinRT operation timed out");
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return null;
		} finally {
			release(asyncInfo);
		}
	}

	private static Pointer results(Pointer operation) {
		PointerByReference out = new PointerByReference();

		if (call(operation, 8, out) < 0) {
			return null;
		}

		return out.getValue();
	}

	/**
	 * Reads the whole stream behind a {@code IRandomAccessStreamReference} into memory.
	 */
	static byte[] readStream(Pointer reference, int maxBytes) {
		PointerByReference openRef = new PointerByReference();

		// Slot 6: IRandomAccessStreamReference.OpenReadAsync.
		if (call(reference, 6, openRef) < 0) {
			return null;
		}

		Pointer operation = openRef.getValue();
		if (operation == null) {
			return null;
		}

		Pointer stream = null;
		Pointer randomAccess = null;

		try {
			stream = await(operation);
			if (stream == null) {
				return null;
			}

			randomAccess = queryInterface(stream, IID_RANDOM_ACCESS_STREAM);
			if (randomAccess == null) {
				return null;
			}

			// Slot 6 of IRandomAccessStream: get_Size, an UInt64.
			Long size = ulongProperty(randomAccess, 6);
			if (size == null || size <= 0L || size > maxBytes) {
				return null;
			}

			return readAll(stream, size.intValue());
		} finally {
			release(randomAccess);
			release(stream);
			release(operation);
		}
	}

	private static byte[] readAll(Pointer stream, int size) {
		Pointer buffer = null;
		Pointer input = null;
		Pointer operation = null;

		try {
			buffer = createBuffer(size);
			if (buffer == null) {
				return null;
			}

			input = queryInterface(stream, IID_INPUT_STREAM);
			if (input == null) {
				return null;
			}

			PointerByReference operationRef = new PointerByReference();

			// Slot 6 of IInputStream: ReadAsync(buffer, count, options).
			if (call(input, 6, buffer, size, 0, operationRef) < 0) {
				return null;
			}

			operation = operationRef.getValue();
			if (operation == null || !awaitStatus(operation)) {
				return null;
			}

			return bufferBytes(buffer);
		} finally {
			release(operation);
			release(input);
			release(buffer);
		}
	}

	private static Pointer createBuffer(int capacity) {
		Pointer factory = activationFactory("Windows.Storage.Streams.Buffer", IID_BUFFER_FACTORY);
		if (factory == null) {
			return null;
		}

		try {
			PointerByReference out = new PointerByReference();

			// Slot 6: IBufferFactory.Create.
			if (call(factory, 6, capacity, out) < 0) {
				return null;
			}

			return out.getValue();
		} finally {
			release(factory);
		}
	}

	private static byte[] bufferBytes(Pointer buffer) {
		// Slot 7 of IBuffer: get_Length.
		Integer length = intProperty(buffer, 7);
		if (length == null || length <= 0) {
			return null;
		}

		Pointer access = queryInterface(buffer, IID_BUFFER_BYTE_ACCESS);
		if (access == null) {
			return null;
		}

		try {
			PointerByReference out = new PointerByReference();

			// Slot 3: IBufferByteAccess.Buffer, right after the three IUnknown slots.
			if (call(access, 3, out) < 0) {
				return null;
			}

			Pointer data = out.getValue();
			return data == null ? null : data.getByteArray(0, length);
		} finally {
			release(access);
		}
	}

	/**
	 * Waits for an operation through IAsyncInfo alone. Used for the progress based async types, whose
	 * result slot differs from IAsyncOperation; a stream read fills the caller's buffer itself.
	 */
	private static boolean awaitStatus(Pointer operation) {
		long deadline = System.nanoTime() + METHOD_TIMEOUT_NANOS;
		PointerByReference asyncInfoRef = new PointerByReference();

		if (call(operation, 0, IID_ASYNC_INFO, asyncInfoRef) < 0) {
			return false;
		}

		Pointer asyncInfo = asyncInfoRef.getValue();
		if (asyncInfo == null) {
			return false;
		}

		try {
			while (System.nanoTime() < deadline) {
				Integer status = intProperty(asyncInfo, 7);
				if (status != null && status == 1) {
					return true;
				}
				if (status != null && (status == 2 || status == 3)) {
					return false;
				}

				Thread.sleep(ASYNC_POLL_MILLIS);
			}

			return false;
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		} finally {
			release(asyncInfo);
		}
	}

	private static Pointer queryInterface(Pointer pointer, Memory iid) {
		PointerByReference out = new PointerByReference();

		if (call(pointer, 0, iid, out) < 0) {
			return null;
		}

		return out.getValue();
	}

	private static Long ulongProperty(Pointer receiver, int slot) {
		LongByReference out = new LongByReference();
		if (call(receiver, slot, out) < 0) {
			return null;
		}

		return out.getValue();
	}

	static final class WinRtException extends RuntimeException {
		WinRtException(String message) {
			super(message);
		}
	}

	private WinRt() {
	}
}
