package io.github.str4ng3r.migration;

import java.io.File;
import java.io.IOException;
import java.net.JarURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Finds the {@link Migration} classes of a package on the classpath, in a directory or inside a
 * jar. Only that package is scanned (not its subpackages) and each class needs a no-arg constructor.
 */
public final class MigrationLoader {
    private MigrationLoader() {
    }

    public static List<Migration> fromPackage(String packageName) throws IOException {
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        return fromPackage(packageName, cl != null ? cl : MigrationLoader.class.getClassLoader());
    }

    /**
     * @throws IllegalArgumentException if the package does not exist on the classpath (usually a
     *                                  typo in the configuration, or the project was not compiled yet)
     */
    public static List<Migration> fromPackage(String packageName, ClassLoader loader) throws IOException {
        String path = packageName.replace('.', '/');
        Enumeration<URL> roots = loader.getResources(path);
        if (!roots.hasMoreElements())
            throw new IllegalArgumentException("Migrations package '" + packageName
                    + "' was not found on the classpath. Check jorm.migrations.package and compile the project.");

        List<String> classNames = new ArrayList<>();
        while (roots.hasMoreElements()) {
            URL url = roots.nextElement();
            if ("file".equals(url.getProtocol())) {
                File dir = new File(URLDecoder.decode(url.getPath(), "UTF-8"));
                File[] files = dir.listFiles();
                if (files != null)
                    for (File f : files) add(classNames, packageName, f.getName());
            } else if ("jar".equals(url.getProtocol())) {
                URLConnection conn = url.openConnection();
                if (conn instanceof JarURLConnection) {
                    conn.setUseCaches(false); // do not keep the jar locked
                    try (JarFile jar = ((JarURLConnection) conn).getJarFile()) {
                        Enumeration<JarEntry> entries = jar.entries();
                        while (entries.hasMoreElements()) {
                            String entry = entries.nextElement().getName();
                            if (entry.startsWith(path + "/") && entry.indexOf('/', path.length() + 1) < 0)
                                add(classNames, packageName, entry.substring(path.length() + 1));
                        }
                    }
                }
            }
        }

        List<Migration> migrations = new ArrayList<>();
        for (String className : classNames) {
            try {
                Class<?> c = Class.forName(className, false, loader);
                if (!Migration.class.isAssignableFrom(c) || c.isInterface()
                        || java.lang.reflect.Modifier.isAbstract(c.getModifiers())) continue;
                java.lang.reflect.Constructor<?> ctor = c.getDeclaredConstructor();
                ctor.setAccessible(true);
                migrations.add((Migration) ctor.newInstance());
            } catch (NoSuchMethodException e) {
                throw new IllegalArgumentException(className + " needs a no-arg constructor to be run as a migration", e);
            } catch (ReflectiveOperationException e) {
                throw new IOException("Cannot instantiate migration " + className, e);
            }
        }
        return migrations;
    }

    private static void add(List<String> out, String packageName, String fileName) {
        if (fileName.endsWith(".class") && fileName.indexOf('$') < 0)
            out.add(packageName + "." + fileName.substring(0, fileName.length() - ".class".length()));
    }
}
