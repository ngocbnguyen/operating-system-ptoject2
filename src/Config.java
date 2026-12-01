import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

record Config(int seed, int jobs, int producers, int consumers, int capacity, int delayMs) {
    static final String HEADER = "seq,actor,event,job_id,occupancy,result";
    private record Range(int min, int max) {}
    private static final Map<String, Range> RANGES = Map.of(
        "seed", new Range(0, 9999), "jobs", new Range(0, 10000),
        "producers", new Range(1, 8), "consumers", new Range(1, 8),
        "capacity", new Range(1, 64), "delay_ms", new Range(0, 10));

    static Config read(Path path) throws IOException {
        Map<String, Integer> values = new HashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(path)) {
            for (String row; (row = reader.readLine()) != null;) {
                String line = row.strip();
                if (line.isEmpty() || line.startsWith("#")) continue;
                int equal = line.indexOf('=');
                if (equal < 0) throw new IllegalArgumentException("expected key=value");
                String key = line.substring(0, equal).strip();
                Range range = RANGES.get(key);
                if (range == null) throw new IllegalArgumentException("unknown key: " + key);
                if (values.containsKey(key))
                    throw new IllegalArgumentException("duplicate key: " + key);
                int value = integer(line.substring(equal + 1).strip());
                if (value < range.min() || value > range.max())
                    throw new IllegalArgumentException("out of range: " + key);
                values.put(key, value);
            }
        }
        for (String key : RANGES.keySet()) {
            if (!values.containsKey(key)) throw new IllegalArgumentException("missing key: " + key);
        }
        return new Config(values.get("seed"), values.get("jobs"), values.get("producers"),
                          values.get("consumers"), values.get("capacity"), values.get("delay_ms"));
    }

    static int integer(String text) {
        try {
            if (!text.matches("[+-]?[0-9]+")) throw new NumberFormatException();
            return Integer.parseInt(text);
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException("invalid integer: " + text);
        }
    }

    int payload(int id) { return (37 * id + 11 * seed) % 1000; }
    int units(int id) { return 1 + (id + seed) % 5; }
    int result(int id) { return payload(id) * units(id) + id; }
}
