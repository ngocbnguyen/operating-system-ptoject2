import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public final class JobQueue {
    private record Job(int id, int payload, int units, boolean stop) {
        String label() { return stop ? "STOP" + id : Integer.toString(id); }
    }

    private final int capacity;
    private final boolean semaphoreMode;
    private final ArrayDeque<Job> items = new ArrayDeque<>();
    private final ReentrantLock mutex = new ReentrantLock();
    private final Condition notEmpty = mutex.newCondition();
    private final Condition notFull = mutex.newCondition();
    private final Semaphore empty;
    private final Semaphore full = new Semaphore(0);
    private final List<String> events;
    private int produced, dequeued, completed, maxOccupancy;
    private long resultSum;

    private JobQueue(Config config, boolean semaphoreMode) {
        this.capacity = config.capacity();
        this.semaphoreMode = semaphoreMode;
        empty = new Semaphore(capacity);
        events = new ArrayList<>(3 * config.jobs() + 2 * config.consumers());
    }

    // The caller holds mutex for queue state and event order.
    private void log(String actor, String event, Job job, String result) {
        events.add((events.size() + 1) + "," + actor + "," + event + "," +
                   job.label() + "," + items.size() + "," + result);
    }

    private void put(String actor, Job job) throws InterruptedException {
        if (semaphoreMode) empty.acquire();
        mutex.lock();
        try {
            if (!semaphoreMode) {
                while (items.size() == capacity) notFull.await();
            }
            items.addLast(job);
            maxOccupancy = Math.max(maxOccupancy, items.size());
            if (!job.stop()) ++produced;
            log(actor, job.stop() ? "STOP_ENQ" : "ENQ", job, "-");
            if (!semaphoreMode) notEmpty.signal();
        } finally {
            mutex.unlock();
        }
        if (semaphoreMode) full.release();
    }

    private Job get(String actor) throws InterruptedException {
        if (semaphoreMode) full.acquire();
        Job job;
        mutex.lock();
        try {
            if (!semaphoreMode) {
                while (items.isEmpty()) notEmpty.await();
            }
            job = items.removeFirst();
            if (!job.stop()) ++dequeued;
            log(actor, job.stop() ? "STOP_GET" : "DEQ", job, "-");
            if (!semaphoreMode) notFull.signal();
        } finally {
            mutex.unlock();
        }
        // Intentional mutation: omit empty.release().
        return job;
    }

    private void done(String actor, Job job, int result) {
        mutex.lock();
        try {
            ++completed;
            resultSum += result;
            log(actor, "DONE", job, Integer.toString(result));
        } finally {
            mutex.unlock();
        }
    }

    private static Thread worker(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setUncaughtExceptionHandler((failed, error) -> abort(failed.getName(), error));
        return thread;
    }

    private static void abort(String actor, Throwable failure) {
        System.err.println("ERROR " + actor + ": " + failure);
        System.exit(1);
    }

    private void consume(String actor, int delayMs) {
        try {
            while (true) {
                Job job = get(actor);
                if (job.stop()) return;
                if (delayMs > 0) Thread.sleep((long) job.units() * delayMs);
                int result = job.payload() * job.units() + job.id();
                done(actor, job, result);
            }
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            abort(actor, failure);
        }
    }

    private void produce(String actor, int index, Config config) {
        try {
            for (int id = index + 1; id <= config.jobs(); id += config.producers())
                put(actor, new Job(id, config.payload(id), config.units(id), false));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            abort(actor, failure);
        }
    }

    private void run(Config config) throws Exception {
        List<Thread> producers = new ArrayList<>();
        List<Thread> consumers = new ArrayList<>();
        long start = System.nanoTime();
        for (int c = 0; c < config.consumers(); c++) {
            String actor = "C" + c;
            Thread thread = worker(actor, () -> consume(actor, config.delayMs()));
            consumers.add(thread);
            thread.start();
        }
        for (int p = 0; p < config.producers(); p++) {
            String actor = "P" + p;
            int index = p;
            Thread thread = worker(actor, () -> produce(actor, index, config));
            producers.add(thread);
            thread.start();
        }
        for (Thread producer : producers) producer.join();
        for (int id = 1; id <= config.consumers(); id++)
            put("MAIN", new Job(id, 0, 0, true));
        for (Thread consumer : consumers) consumer.join();
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        try (BufferedWriter trace = Files.newBufferedWriter(Path.of("events.csv"))) {
            trace.write(Config.HEADER);
            trace.newLine();
            for (String event : events) {
                trace.write(event);
                trace.newLine();
            }
        }
        System.out.printf("jobs=%d%nproduced=%d%ndequeued=%d%ncompleted=%d%n" +
                          "result_sum=%d%nmax_occupancy=%d%nelapsed_ms=%d%n",
                          config.jobs(), produced, dequeued, completed, resultSum, maxOccupancy, elapsed);
    }

    public static void main(String[] args) {
        try {
            if (args.length != 2 || !(args[0].equals("cv") || args[0].equals("sem")))
                throw new IllegalArgumentException("usage: JobQueue cv|sem CONFIG");
            Config config = Config.read(Path.of(args[1]));
            new JobQueue(config, args[0].equals("sem")).run(config);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            abort("MAIN", failure);
        } catch (Exception | OutOfMemoryError failure) {
            abort("MAIN", failure);
        }
    }
}
