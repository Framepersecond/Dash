package dash.offsite;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/** Bandwidth cap: callers report the bytes they moved and are delayed so the average stays under the limit. Thread-safe. */
public final class Throttle {
    private final long bytesPerSecond;
    private final LongSupplier nanos;
    private final LongConsumer sleepNanos;
    private long startedAt = -1;
    private long moved;

    public Throttle(long bytesPerSecond) {
        this(bytesPerSecond, System::nanoTime, n -> {
            try {
                Thread.sleep(n / 1_000_000L, (int) (n % 1_000_000L));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
    }

    public Throttle(long bytesPerSecond, LongSupplier nanos, LongConsumer sleepNanos) {
        this.bytesPerSecond = bytesPerSecond;
        this.nanos = nanos;
        this.sleepNanos = sleepNanos;
    }

    /** {@code null} when there is no limit. */
    public static Throttle ofKbps(long kilobytesPerSecond) {
        return kilobytesPerSecond <= 0 ? null : new Throttle(kilobytesPerSecond * 1024L);
    }

    public void acquire(long bytes) {
        if (bytesPerSecond <= 0 || bytes <= 0) {
            return;
        }
        long wait;
        synchronized (this) {
            long now = nanos.getAsLong();
            if (startedAt < 0) {
                startedAt = now;
            }
            moved += bytes;
            long due = startedAt + (long) ((double) moved / bytesPerSecond * 1_000_000_000d);
            wait = due - now;
        }
        if (wait > 0) {
            sleepNanos.accept(wait);
        }
    }

    public static InputStream wrap(InputStream in, Throttle throttle) {
        if (throttle == null) {
            return in;
        }
        return new InputStream() {
            @Override
            public int read() throws IOException {
                int b = in.read();
                if (b >= 0) {
                    throttle.acquire(1);
                }
                return b;
            }

            @Override
            public int read(byte[] buf, int off, int len) throws IOException {
                int n = in.read(buf, off, Math.min(len, 16 * 1024));
                if (n > 0) {
                    throttle.acquire(n);
                }
                return n;
            }

            @Override
            public void close() throws IOException {
                in.close();
            }
        };
    }

    public static OutputStream wrap(OutputStream out, Throttle throttle) {
        if (throttle == null) {
            return out;
        }
        return new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                out.write(b);
                throttle.acquire(1);
            }

            @Override
            public void write(byte[] buf, int off, int len) throws IOException {
                out.write(buf, off, len);
                throttle.acquire(len);
            }

            @Override
            public void flush() throws IOException {
                out.flush();
            }

            @Override
            public void close() throws IOException {
                out.close();
            }
        };
    }
}
