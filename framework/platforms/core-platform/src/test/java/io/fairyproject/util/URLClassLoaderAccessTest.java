package io.fairyproject.util;

import org.junit.jupiter.api.Test;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class URLClassLoaderAccessTest {

    @Test
    void createShouldNotFailForUrlClassLoader() throws Exception {
        try (URLClassLoader classLoader = new URLClassLoader(new URL[0], null)) {
            assertDoesNotThrow(() -> URLClassLoaderAccess.create(classLoader));
        }
    }

    @Test
    void addPathShouldExtendUrlClassLoaderClasspath() throws Exception {
        Path path = Files.createTempDirectory("url-class-loader-access-test");
        URL url = path.toUri().toURL();

        try (URLClassLoader classLoader = new URLClassLoader(new URL[0], null)) {
            URLClassLoaderAccess access = URLClassLoaderAccess.create(classLoader);
            access.addPath(path);

            assertTrue(Arrays.asList(classLoader.getURLs()).contains(url));
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @Test
    void subclassShouldBeReachedThroughItsOwnAddUrl() throws Exception {
        // Reflection wins on Java 8, where nothing is encapsulated yet
        assumeTrue(URLClassLoaderAccess.javaFeatureVersion() >= 9);

        Path path = Files.createTempDirectory("url-class-loader-access-test");
        URL url = path.toUri().toURL();

        try (PluginLikeClassLoader classLoader = new PluginLikeClassLoader()) {
            URLClassLoaderAccess access = URLClassLoaderAccess.create(classLoader);
            // Not one of the accessors that depend on JDK internals, which is what broke on Java 27
            assertEquals("SubclassLookup", access.getClass().getSimpleName());

            access.addPath(path);

            assertEquals(1, classLoader.added);
            assertTrue(Arrays.asList(classLoader.getURLs()).contains(url));
        } finally {
            Files.deleteIfExists(path);
        }
    }

    @Test
    void missingClassLoaderShouldExplainItself() {
        URLClassLoaderAccess access = URLClassLoaderAccess.create(null);

        UnsupportedOperationException exception = assertThrows(
                UnsupportedOperationException.class,
                () -> access.addURL(new URL("file:/library.jar"))
        );
        assertTrue(exception.getMessage().contains("not a URLClassLoader"));
    }

    /**
     * Stands in for a plugin class loader: a URLClassLoader subclass declared outside the JDK.
     */
    private static final class PluginLikeClassLoader extends URLClassLoader {

        private int added;

        private PluginLikeClassLoader() {
            super(new URL[0], null);
        }

        @Override
        protected void addURL(URL url) {
            this.added++;
            super.addURL(url);
        }
    }
}
