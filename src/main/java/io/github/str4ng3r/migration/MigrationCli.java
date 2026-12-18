package io.github.str4ng3r.migration;

import java.io.PrintStream;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Command line for migrations, configured by {@code jorm.properties}.
 *
 * <pre>
 * java -cp app.jar:drivers/* io.github.str4ng3r.migration.MigrationCli run
 *
 *   run               apply the pending migrations
 *   revert            revert the most recent migration
 *   show              list migrations: [X] applied, [ ] pending
 *   create NAME       write an empty migration
 *   generate NAME     write a migration with the difference between the entities and the database
 * </pre>
 *
 * {@code run}, {@code revert} and {@code show} use the compiled migration classes, so compile the
 * project after {@code create} or {@code generate}. The exit code is 0 on success and 1 on error.
 */
public final class MigrationCli {
    private MigrationCli() {
    }

    public static void main(String[] args) {
        int code;
        try {
            code = execute(MigrationConfig.load(), args, System.out);
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
            code = 1;
        }
        System.exit(code);
    }

    /** Opens its own connection from the configuration, except for {@code create}, which needs none. */
    public static int execute(MigrationConfig config, String[] args, PrintStream out) {
        if (args.length > 0 && !args[0].equals("create") && isKnown(args[0])) {
            try (Connection c = config.connect()) {
                return execute(config, c, args, out);
            } catch (Exception e) {
                out.println("Error: " + e.getMessage());
                return 1;
            }
        }
        return execute(config, null, args, out);
    }

    /** Runs one command on a connection you provide (it is not closed). */
    public static int execute(MigrationConfig config, Connection connection, String[] args, PrintStream out) {
        if (args.length == 0 || !isKnown(args[0])) {
            out.println("Usage: run | revert | show | create NAME | generate NAME");
            return 1;
        }
        try {
            switch (args[0]) {
                case "create": {
                    Path file = MigrationGenerator.create(name(args), config.getDirectory(), config.getPackage());
                    out.println("Migration " + file + " has been generated successfully.");
                    return 0;
                }
                case "generate": {
                    List<Class<?>> entities = config.getEntities();
                    if (entities.isEmpty()) {
                        out.println("Error: jorm.entities is empty, nothing to compare with the database");
                        return 1;
                    }
                    Path file = MigrationGenerator.generate(connection, name(args), config.getDirectory(),
                            config.getPackage(), entities.toArray(new Class<?>[0]));
                    out.println(file == null ? "No changes in database schema were found"
                            : "Migration " + file + " has been generated successfully.");
                    return 0;
                }
                case "run": {
                    List<String> executed = new MigrationRunner(connection)
                            .run(MigrationLoader.fromPackage(config.getPackage()));
                    if (executed.isEmpty()) out.println("No migrations are pending");
                    for (String n : executed) out.println("Executed " + n);
                    return 0;
                }
                case "revert": {
                    String reverted = new MigrationRunner(connection)
                            .revert(MigrationLoader.fromPackage(config.getPackage()));
                    out.println(reverted == null ? "No migrations to revert" : "Reverted " + reverted);
                    return 0;
                }
                default: { // show
                    List<Migration> all = MigrationLoader.fromPackage(config.getPackage());
                    MigrationRunner runner = new MigrationRunner(connection);
                    Set<String> pending = new HashSet<>(runner.pending(all));
                    for (String n : runner.applied()) out.println("[X] " + n);
                    for (Migration m : sortedPending(all, pending)) out.println("[ ] " + m.name());
                    return 0;
                }
            }
        } catch (Exception e) {
            out.println("Error: " + e.getMessage());
            return 1;
        }
    }

    private static List<Migration> sortedPending(List<Migration> all, Set<String> pending) {
        List<Migration> out = new java.util.ArrayList<>();
        for (Migration m : all) if (pending.contains(m.name())) out.add(m);
        out.sort((a, b) -> Long.compare(a.timestamp(), b.timestamp()));
        return out;
    }

    private static boolean isKnown(String command) {
        return command.equals("run") || command.equals("revert") || command.equals("show")
                || command.equals("create") || command.equals("generate");
    }

    private static String name(String[] args) {
        if (args.length < 2) throw new IllegalArgumentException("Usage: " + args[0] + " NAME");
        return args[1];
    }
}
