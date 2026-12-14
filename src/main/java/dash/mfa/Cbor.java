package dash.mfa;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Just enough CBOR (RFC 8949) to read WebAuthn attestation objects and COSE keys: definite lengths only, unsigned and
 * negative integers ({@code Long}), byte strings ({@code byte[]}), text ({@code String}), arrays ({@code List}), maps
 * ({@code Map<Object,Object>}), tags (skipped) and the simple values true/false/null. Platform free.
 */
public final class Cbor {
    private static final int MAX_DEPTH = 8;
    private static final int MAX_ITEMS = 256;

    private final byte[] data;
    private int pos;

    private Cbor(byte[] data, int pos) {
        this.data = data;
        this.pos = pos;
    }

    /** Decoded value plus the number of bytes it occupied. */
    public record Item(Object value, int length) {
    }

    public static Item decode(byte[] data, int offset) {
        Cbor reader = new Cbor(data, offset);
        Object value = reader.read(0);
        return new Item(value, reader.pos - offset);
    }

    public static Object decode(byte[] data) {
        Item item = decode(data, 0);
        if (item.length() != data.length) {
            throw new IllegalArgumentException("trailing CBOR data");
        }
        return item.value();
    }

    private Object read(int depth) {
        if (depth > MAX_DEPTH || pos >= data.length) {
            throw new IllegalArgumentException("bad CBOR");
        }
        int initial = data[pos++] & 0xFF;
        int major = initial >>> 5;
        int info = initial & 0x1F;
        if (major == 7) {
            return switch (info) {
                case 20 -> Boolean.FALSE;
                case 21 -> Boolean.TRUE;
                case 22, 23 -> null;
                default -> throw new IllegalArgumentException("unsupported simple value");
            };
        }
        long arg = argument(info);
        switch (major) {
            case 0:
                return arg;
            case 1:
                return -1 - arg;
            case 2: {
                byte[] out = take(arg);
                return out;
            }
            case 3:
                return new String(take(arg), StandardCharsets.UTF_8);
            case 4: {
                if (arg > MAX_ITEMS) {
                    throw new IllegalArgumentException("array too long");
                }
                List<Object> list = new ArrayList<>();
                for (long i = 0; i < arg; i++) {
                    list.add(read(depth + 1));
                }
                return list;
            }
            case 5: {
                if (arg > MAX_ITEMS) {
                    throw new IllegalArgumentException("map too large");
                }
                Map<Object, Object> map = new LinkedHashMap<>();
                for (long i = 0; i < arg; i++) {
                    Object key = read(depth + 1);
                    if (map.put(key, read(depth + 1)) != null) {
                        throw new IllegalArgumentException("duplicate map key");
                    }
                }
                return map;
            }
            case 6:
                return read(depth + 1);
            default:
                throw new IllegalArgumentException("bad CBOR");
        }
    }

    private long argument(int info) {
        if (info < 24) {
            return info;
        }
        int bytes = switch (info) {
            case 24 -> 1;
            case 25 -> 2;
            case 26 -> 4;
            case 27 -> 8;
            default -> throw new IllegalArgumentException("indefinite length not supported");
        };
        if (pos + bytes > data.length) {
            throw new IllegalArgumentException("truncated CBOR");
        }
        long value = 0;
        for (int i = 0; i < bytes; i++) {
            value = (value << 8) | (data[pos++] & 0xFF);
        }
        if (value < 0) {
            throw new IllegalArgumentException("number too large");
        }
        return value;
    }

    private byte[] take(long length) {
        if (length < 0 || length > data.length - pos) {
            throw new IllegalArgumentException("truncated CBOR");
        }
        byte[] out = new byte[(int) length];
        System.arraycopy(data, pos, out, 0, out.length);
        pos += out.length;
        return out;
    }
}
