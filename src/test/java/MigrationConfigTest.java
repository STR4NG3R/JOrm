import io.github.str4ng3r.migration.Migration;
import io.github.str4ng3r.migration.MigrationConfig;
import io.github.str4ng3r.migration.MigrationLoader;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Properties;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static junit.framework.TestCase.*;

/** Configuration and package scanning; no database needed. */
public class MigrationConfigTest {

    private static Properties props(String... kv) {
        Properties p = new Properties();
        for (int i = 0; i < kv.length; i += 2) p.setProperty(kv[i], kv[i + 1]);
        return p;
    }

    @Test
    public void defaults() {
        MigrationConfig c = MigrationConfig.from(props("jorm.migrations.package", "app.migrations"));
        assertEquals("app.migrations", c.getPackage());
        assertEquals(Paths.get("src/main/java/app/migrations"), c.getDirectory());
        assertFalse("must not run on startup unless asked", c.isRunOnStartup());
        assertTrue(c.getEntities().isEmpty());
    }

    @Test
    public void explicitValuesAndEntities() {
        MigrationConfig c = MigrationConfig.from(props(
                "jorm.migrations.package", "app.migrations",
                "jorm.migrations.directory", "custom/dir",
                "jorm.migrations.run-on-startup", " true ",
                "jorm.entities", "dao.UserDao, dao.MigProduct"));
        assertEquals(Paths.get("custom/dir"), c.getDirectory());
        assertTrue(c.isRunOnStartup());
        assertEquals(2, c.getEntities().size());
        assertEquals("dao.MigProduct", c.getEntities().get(1).getName());
    }

    @Test
    public void packageIsRequiredAndUnknownEntityIsReported() {
        try {
            MigrationConfig.from(props()).getPackage();
            fail();
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("jorm.migrations.package"));
        }
        try {
            MigrationConfig.from(props("jorm.entities", "no.such.Entity")).getEntities();
            fail();
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("no.such.Entity"));
        }
    }

    @Test
    public void variablesComeFromSystemPropertiesAndMissingOnesFail() {
        System.setProperty("JORM_TEST_PKG", "from.property");
        try {
            assertEquals("from.property",
                    MigrationConfig.from(props("jorm.migrations.package", "${JORM_TEST_PKG}")).getPackage());
        } finally {
            System.clearProperty("JORM_TEST_PKG");
        }
        try {
            MigrationConfig.from(props("jorm.migrations.package", "${JORM_UNDEFINED_VAR}")).getPackage();
            fail();
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("JORM_UNDEFINED_VAR"));
        }
    }

    @Test
    public void loadsFromAFile() throws Exception {
        Path file = Files.createTempFile("jorm", ".properties");
        Files.write(file, "jorm.migrations.package=from.file\n".getBytes(StandardCharsets.UTF_8));
        assertEquals("from.file", MigrationConfig.load(file).getPackage());
    }

    @Test
    public void scansAPackageInADirectoryAndIgnoresOtherClasses() throws Exception {
        List<Migration> found = MigrationLoader.fromPackage("testmigrations");
        assertEquals(1, found.size());
        assertEquals("CreateMigThings1800000000100", found.get(0).name());
    }

    @Test
    public void unknownPackageFailsLoudly() throws Exception {
        try {
            MigrationLoader.fromPackage("does.not.exist");
            fail();
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("does.not.exist"));
        }
    }

    @Test
    public void scansAPackageInsideAJar() throws Exception {
        Path work = Files.createTempDirectory("jorm-jar");
        Path src = work.resolve("jarmig");
        Files.createDirectories(src);
        Files.write(src.resolve("InJar1800000000200.java"), ("package jarmig;\n"
                + "import io.github.str4ng3r.migration.*;\n"
                + "public class InJar1800000000200 implements Migration {\n"
                + "  public void up(MigrationContext c) {}\n"
                + "  public void down(MigrationContext c) {}\n"
                + "}\n").getBytes(StandardCharsets.UTF_8));
        String libs = new File(Migration.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
        int rc = javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-classpath", libs, "-d", work.toString(), src.resolve("InJar1800000000200.java").toString());
        assertEquals(0, rc);

        File jar = work.resolve("migrations.jar").toFile();
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
            out.putNextEntry(new JarEntry("jarmig/"));
            out.closeEntry();
            out.putNextEntry(new JarEntry("jarmig/InJar1800000000200.class"));
            out.write(Files.readAllBytes(src.resolve("InJar1800000000200.class")));
            out.closeEntry();
        }

        try (URLClassLoader loader = new URLClassLoader(new URL[]{jar.toURI().toURL()},
                MigrationConfigTest.class.getClassLoader())) {
            List<Migration> found = MigrationLoader.fromPackage("jarmig", loader);
            assertEquals(1, found.size());
            assertEquals("InJar1800000000200", found.get(0).name());
        }
    }
}
