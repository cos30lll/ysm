package org.ysm.creator;

import java.lang.ref.PhantomReference;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/** One explicit or GC-driven release per native allocation on Android 12. */
public final class AndroidCleaner {
    private static final ReferenceQueue<Object> QUEUE = new ReferenceQueue<>();
    private static final Set<Cleanable> LIVE = ConcurrentHashMap.newKeySet();

    static {
        Thread worker = new Thread(() -> {
            for (;;) {
                try {
                    ((Cleanable) QUEUE.remove()).clean();
                } catch (InterruptedException ignored) {
                    // The process owns this daemon for its entire lifetime.
                } catch (Throwable failure) {
                    android.util.Log.e("YsmCreator", "Native buffer cleanup failed", failure);
                }
            }
        }, "YSM author buffer cleanup");
        worker.setDaemon(true);
        worker.start();
    }

    public static AndroidCleaner create() { return new AndroidCleaner(); }

    public Cleanable register(Object owner, Runnable release) {
        Cleanable entry = new Cleanable(owner, release);
        LIVE.add(entry);
        Reference.reachabilityFence(owner);
        return entry;
    }

    public static final class Cleanable extends PhantomReference<Object> {
        private final AtomicReference<Runnable> release;
        private Cleanable(Object owner, Runnable release) {
            super(owner, QUEUE);
            this.release = new AtomicReference<>(release);
        }
        public void clean() {
            Runnable action = release.getAndSet(null);
            if (action == null) return;
            LIVE.remove(this);
            clear();
            action.run();
        }
    }
}
