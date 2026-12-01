import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

public final class Race {
    private final AtomicInteger counter = new AtomicInteger();
    private final CyclicBarrier bothRead = new CyclicBarrier(2);
    private final ReentrantLock incrementMutex = new ReentrantLock();
    private final Object outputMutex = new Object();
    private int step;

    private void log(int id, String action, int temporary) {
        System.out.printf("%d W%d %s temporary=%d%n", ++step, id, action, temporary);
    }

    private void increment(int id, boolean forced)
        throws InterruptedException, BrokenBarrierException {
        int temporary;
        synchronized (outputMutex) {
            temporary = counter.get();
            log(id, "READ", temporary);
            ++temporary;
            log(id, "ADD", temporary);
        }
        if (forced) bothRead.await();
        synchronized (outputMutex) {
            counter.set(temporary);
            log(id, "WRITE", temporary);
        }
    }

    private void work(int id, boolean forced) {
        try {
            if (forced) {
                increment(id, true);
            } else {
                incrementMutex.lock();
                try {
                    increment(id, false);
                } finally {
                    incrementMutex.unlock();
                }
            }
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            abort(failure);
        } catch (BrokenBarrierException failure) {
            abort(failure);
        }
    }

    private static void abort(Throwable failure) {
        System.err.println("ERROR: " + failure);
        System.exit(1);
    }

    public static void main(String[] args) {
        if (args.length != 1 || !(args[0].equals("forced") || args[0].equals("repaired"))) {
            System.err.println("usage: Race forced|repaired");
            System.exit(1);
        }
        Race race = new Race();
        boolean forced = args[0].equals("forced");
        Thread first = new Thread(() -> race.work(0, forced));
        Thread second = new Thread(() -> race.work(1, forced));
        first.setUncaughtExceptionHandler((thread, error) -> abort(error));
        second.setUncaughtExceptionHandler((thread, error) -> abort(error));
        try {
            first.start();
            second.start();
            first.join();
            second.join();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            abort(failure);
        } catch (RuntimeException | OutOfMemoryError failure) {
            abort(failure);
        }
        int observed = race.counter.get();
        System.out.printf("%d MAIN final counter=%d%n", ++race.step, observed);
        if (observed != (forced ? 1 : 2)) System.exit(1);
    }
}
