package com.offlineupi.simulator;

import java.util.HashMap;
import java.util.Map;

/**
 * Command-line stand-in for the Android app.
 *
 * <pre>
 *   java -jar device-simulator.jar demo
 *   java -jar device-simulator.jar surge --payers=100 --packets=50000 --copies=2 --concurrency=32 --batch=200
 * </pre>
 *
 * Common options: --settlement=http://localhost:8081 --gateway=http://localhost:8080
 * --ops-user=ops --ops-password=ops-password --bridge-id=bridge-loadtest --bridge-secret=...
 */
public final class Simulator {

    private Simulator() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || !(args[0].equals("demo") || args[0].equals("surge"))) {
            System.out.println("usage: simulator (demo|surge) [--option=value ...]");
            System.exit(2);
        }
        Options options = Options.parse(args);
        ApiClient api = new ApiClient(
                options.get("settlement", "http://localhost:8081"),
                options.get("gateway", "http://localhost:8080"),
                options.get("ops-user", "ops"),
                options.get("ops-password", "ops-password"));
        int exit = switch (args[0]) {
            case "demo" -> new DemoScenario(api, options).run();
            case "surge" -> new SurgeScenario(api, options).run();
            default -> 2;
        };
        System.exit(exit);
    }

    /** --key=value arguments. */
    record Options(Map<String, String> values) {

        static Options parse(String[] args) {
            Map<String, String> values = new HashMap<>();
            for (int i = 1; i < args.length; i++) {
                String arg = args[i];
                if (!arg.startsWith("--") || !arg.contains("=")) {
                    throw new IllegalArgumentException("Expected --key=value, got " + arg);
                }
                int eq = arg.indexOf('=');
                values.put(arg.substring(2, eq), arg.substring(eq + 1));
            }
            return new Options(values);
        }

        String get(String key, String fallback) {
            return values.getOrDefault(key, fallback);
        }

        int getInt(String key, int fallback) {
            return values.containsKey(key) ? Integer.parseInt(values.get(key)) : fallback;
        }
    }
}
