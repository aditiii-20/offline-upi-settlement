package com.offlineupi.simulator;

/**
 * Command-line stand-in for the Android app. Runs the end-to-end demo against a running settlement service.
 *
 * <pre>
 *   java -jar device-simulator.jar [server-url] [ops-user] [ops-password]
 * </pre>
 * Defaults: http://localhost:8081 ops ops-password
 */
public final class Simulator {

    private Simulator() {
    }

    public static void main(String[] args) throws Exception {
        String url = args.length > 0 ? args[0] : "http://localhost:8081";
        String opsUser = args.length > 1 ? args[1] : "ops";
        String opsPassword = args.length > 2 ? args[2] : "ops-password";
        int exit = new DemoScenario(new ApiClient(url, opsUser, opsPassword)).run();
        System.exit(exit);
    }
}
