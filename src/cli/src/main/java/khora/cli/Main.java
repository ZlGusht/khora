package khora.cli;

import java.time.Clock;

/** Runs the CLI with the process environment and the system clock, and exits with its code. */
public final class Main {

    private Main() {}

    public static void main(String[] args) {
        System.exit(new Cli(System.getenv(), Clock.systemDefaultZone(), System.out, System.err).run(args));
    }
}
