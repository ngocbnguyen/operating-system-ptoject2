import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;

public final class TraceChecker {
    private enum State { UNSEEN, QUEUED, RUNNING, FINISHED }

    private final Config config;
    private final ArrayDeque<String> fifo = new ArrayDeque<>();
    private final State[] jobs;
    private final int[] active;
    private final boolean[] stopped, stopSeen;
    private int produced, dequeued, completed, stopCount, ended;
    private long resultSum;

    private TraceChecker(Config config) {
        this.config = config;
        jobs = new State[config.jobs() + 1];
        Arrays.fill(jobs, State.UNSEEN);
        active = new int[config.consumers()];
        stopped = new boolean[config.consumers()];
        stopSeen = new boolean[config.consumers() + 1];
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalArgumentException(reason);
    }

    private static int index(String label, String prefix, int min, int max) {
        require(label.startsWith(prefix), "invalid actor or ID prefix");
        int value = Config.integer(label.substring(prefix.length()));
        require(value >= min && value <= max, "actor or ID out of bounds");
        require(label.equals(prefix + value), "noncanonical actor or ID");
        return value;
    }

    private void event(String row, int sequence) {
        String[] fields = row.split(",", -1);
        require(fields.length == 6, "expected six CSV fields");
        require(Config.integer(fields[0]) == sequence, "unexpected sequence number");
        String actor = fields[1], event = fields[2], job = fields[3], result = fields[5];
        boolean stop = event.equals("STOP_ENQ") || event.equals("STOP_GET");
        int id = stop ? index(job, "STOP", 1, config.consumers())
                      : index(job, "", 1, config.jobs());
        if (!event.equals("DONE")) require(result.equals("-"), "expected '-' result");

        switch (event) {
            case "ENQ" -> enqueue(actor, job, id);
            case "STOP_ENQ" -> enqueueStop(actor, job, id);
            case "DEQ", "STOP_GET", "DONE" -> consumerEvent(actor, event, job, id, result);
            default -> throw new IllegalArgumentException("unknown event: " + event);
        }
        int occupancy = Config.integer(fields[4]);
        require(occupancy >= 0 && occupancy <= config.capacity(), "occupancy out of bounds");
        require(occupancy == fifo.size(), "occupancy differs from replay");
    }

    private void enqueue(String actor, String job, int id) {
        int producer = index(actor, "P", 0, config.producers() - 1);
        require((id - 1) % config.producers() == producer, "wrong producer");
        require(jobs[id] == State.UNSEEN, "duplicate ENQ");
        require(stopCount == 0, "real ENQ after shutdown started");
        jobs[id] = State.QUEUED;
        ++produced;
        fifo.addLast(job);
    }

    private void enqueueStop(String actor, String job, int id) {
        require(actor.equals("MAIN"), "STOP_ENQ actor must be MAIN");
        require(produced == config.jobs(), "STOP before all real jobs were enqueued");
        require(!stopSeen[id], "duplicate STOP_ENQ");
        stopSeen[id] = true;
        ++stopCount;
        fifo.addLast(job);
    }

    private void consumerEvent(String actor, String event, String job, int id, String result) {
        int consumer = index(actor, "C", 0, config.consumers() - 1);
        require(!stopped[consumer], "consumer acted after STOP_GET");
        if (event.equals("DONE")) {
            require(active[consumer] == id && jobs[id] == State.RUNNING,
                    "DONE does not match consumer's active job");
            int actual = Config.integer(result);
            require(actual == config.result(id), "incorrect DONE result");
            jobs[id] = State.FINISHED;
            active[consumer] = 0;
            ++completed;
            resultSum += actual;
            return;
        }

        require(active[consumer] == 0, "consumer already processing a job");
        require(job.equals(fifo.peekFirst()), "removal violates FIFO");
        fifo.removeFirst();
        if (event.equals("STOP_GET")) {
            stopped[consumer] = true;
            ++ended;
        } else {
            require(jobs[id] == State.QUEUED, "job was not queued");
            jobs[id] = State.RUNNING;
            active[consumer] = id;
            ++dequeued;
        }
    }

    private void finish(int sequence) {
        require(fifo.isEmpty(), "queue is not empty");
        for (int id : active) require(id == 0, "unfinished consumer job");
        require(produced == config.jobs() && dequeued == config.jobs() && completed == config.jobs(),
                "incomplete real-job accounting");
        require(stopCount == config.consumers() && ended == config.consumers(), "incomplete shutdown");
        require(sequence == 3 * config.jobs() + 2 * config.consumers(), "wrong event count");
        long expected = 0;
        for (int id = 1; id <= config.jobs(); ++id) expected += config.result(id);
        require(resultSum == expected, "incorrect result_sum");
        System.out.printf("PASS jobs=%d produced=%d dequeued=%d completed=%d result_sum=%d events=%d%n",
                          config.jobs(), produced, dequeued, completed, resultSum, sequence);
    }

    public static void main(String[] args) {
        String location = "configuration";
        try {
            require(args.length == 2, "usage: TraceChecker CONFIG events.csv");
            TraceChecker checker = new TraceChecker(Config.read(Path.of(args[0])));
            location = "header";
            int sequence = 0;
            try (BufferedReader reader = Files.newBufferedReader(Path.of(args[1]))) {
                require(Config.HEADER.equals(reader.readLine()), "missing or invalid CSV header");
                for (String row; (row = reader.readLine()) != null;) {
                    location = "event " + ++sequence;
                    checker.event(row, sequence);
                }
            }
            location = "EOF";
            checker.finish(sequence);
        } catch (IOException | IllegalArgumentException failure) {
            System.err.println("FAIL " + location + ": " + failure.getMessage());
            System.exit(1);
        }
    }
}
