package io.fairyproject.util;

import io.fairyproject.Debug;
import io.fairyproject.util.exceptionally.ThrowingRunnable;
import io.github.toolfactory.jvm.Driver;
import org.jetbrains.annotations.NotNull;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Collection;
import java.util.function.Supplier;

/**
 * Provides access to {@link URLClassLoader}#addURL.
 */
public abstract class URLClassLoaderAccess {

    private final URLClassLoader classLoader;

    protected URLClassLoaderAccess(URLClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    /**
     * Creates a {@link URLClassLoaderAccess} for the given class loader.
     *
     * @param classLoader the class loader
     * @return the access object
     */
    public static URLClassLoaderAccess create(URLClassLoader classLoader) {
        if (classLoader == null)
            return Noop.NOT_A_URL_CLASS_LOADER;

        if (Reflection.isSupported()) {
            Debug.log("Using Reflection URL class loader access");
            return new Reflection(classLoader);
        }

        URLClassLoaderAccess access = URLClassLoaderAccess.tryCreate("subclass lookup", () -> new SubclassLookup(classLoader));
        if (access != null)
            return access;

        if (JvmDriver.isSupported()) {
            access = URLClassLoaderAccess.tryCreate("JVM driver", () -> new JvmDriver(classLoader));
            if (access != null)
                return access;
        }

        access = URLClassLoaderAccess.tryCreate("Unsafe", () -> new Unsafe(classLoader));
        if (access != null)
            return access;

        Debug.log("Using NoOp URL class loader access");
        return Noop.UNREACHABLE;
    }

    private static URLClassLoaderAccess tryCreate(String name, Supplier<URLClassLoaderAccess> supplier) {
        try {
            URLClassLoaderAccess access = supplier.get();
            Debug.log("Using %s URL class loader access", name);
            return access;
        } catch (Throwable throwable) {
            Debug.warn("%s URL class loader access is unavailable: %s", name, throwable.toString());
            return null;
        }
    }

    /**
     * @return the feature release of the running JVM: 8 for {@code 1.8.0_412}, 27 for {@code 27.0.1}
     */
    static int javaFeatureVersion() {
        String version = System.getProperty("java.specification.version", "1.8");
        if (version.startsWith("1."))
            version = version.substring(2);
        try {
            return Integer.parseInt(version);
        } catch (NumberFormatException e) {
            return 8;
        }
    }

    /**
     * Adds the given URL to the class loader.
     *
     * @param url the URL to add
     */
    public abstract void addURL(@NotNull URL url);

    public void addPath(@NotNull Path path) {
        ThrowingRunnable.sneaky(() -> this.addURL(path.toUri().toURL())).run();
    }

    /**
     * Accesses using reflection, not supported on Java 9+.
     */
    private static class Reflection extends URLClassLoaderAccess {
        private static final Method ADD_URL_METHOD;

        static {
            Method addUrlMethod;
            try {
                addUrlMethod = URLClassLoader.class.getDeclaredMethod("addURL", URL.class);
                addUrlMethod.setAccessible(true);
            } catch (Throwable e) {
                addUrlMethod = null;
            }
            ADD_URL_METHOD = addUrlMethod;
        }

        private static boolean isSupported() {
            return ADD_URL_METHOD != null;
        }

        Reflection(URLClassLoader classLoader) {
            super(classLoader);
        }

        @Override
        public void addURL(@NotNull URL url) {
            try {
                ADD_URL_METHOD.invoke(super.classLoader, url);
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }
    }

    /**
     * Calls the protected {@code addURL} through a method handle looked up in the class loader's own class.
     * <p>
     * Needs Java 9+, and a class loader that is a subclass of {@link URLClassLoader} declared outside the JDK,
     * which every plugin class loader is: packages of an unnamed module are open to everyone, and a subclass
     * may call the protected method it inherits. No JVM flag, no JDK internal is involved, so unlike the two
     * accessors below this one does not break when a Java release reshapes {@code URLClassPath}.
     */
    private static class SubclassLookup extends URLClassLoaderAccess {

        private final MethodHandle addUrlHandle;

        SubclassLookup(URLClassLoader classLoader) {
            super(classLoader);

            Class<?> type = classLoader.getClass();
            try {
                // MethodHandles#privateLookupIn, which this module cannot reference: it compiles against Java 8
                Method privateLookupIn = MethodHandles.class.getMethod("privateLookupIn", Class.class, MethodHandles.Lookup.class);
                MethodHandles.Lookup lookup = (MethodHandles.Lookup) privateLookupIn.invoke(null, type, MethodHandles.lookup());
                this.addUrlHandle = lookup
                        .findVirtual(type, "addURL", MethodType.methodType(void.class, URL.class))
                        .bindTo(classLoader);
            } catch (Throwable e) {
                throw new IllegalStateException("Unable to look up addURL in " + type.getName() + ".", e);
            }
        }

        @Override
        public void addURL(@NotNull URL url) {
            try {
                this.addUrlHandle.invoke(url);
            } catch (Throwable e) {
                throw new RuntimeException(e);
            }
        }
    }

    /**
     * The URL lists inside {@code jdk.internal.loader.URLClassPath}, for the accessors that have to write them
     * directly.
     */
    private static class ClassPath {

        // Java 27+ keeps a single list
        private final Collection<URL> searchPath;
        // Up to Java 26: the URLs not opened yet, and every URL
        private final Collection<URL> unopenedURLs;
        private final Collection<URL> pathURLs;

        @SuppressWarnings("unchecked")
        ClassPath(URLClassLoader classLoader, FieldReader reader) throws NoSuchFieldException {
            Object ucp = reader.read(URLClassLoader.class, classLoader, "ucp");

            Collection<URL> unopenedURLs;
            try {
                unopenedURLs = (Collection<URL>) reader.read(ucp.getClass(), ucp, "unopenedUrls");
            } catch (NoSuchFieldException e) {
                this.searchPath = (Collection<URL>) reader.read(ucp.getClass(), ucp, "searchPath");
                this.unopenedURLs = null;
                this.pathURLs = null;
                return;
            }

            this.searchPath = null;
            this.unopenedURLs = unopenedURLs;
            this.pathURLs = (Collection<URL>) reader.read(ucp.getClass(), ucp, "path");
        }

        // What URLClassPath#addURL does in each layout, under the monitor it holds for it
        void add(URL url) {
            if (this.searchPath != null) {
                synchronized (this.searchPath) {
                    if (!this.searchPath.contains(url))
                        this.searchPath.add(url);
                }
                return;
            }

            synchronized (this.unopenedURLs) {
                if (!this.pathURLs.contains(url)) {
                    this.unopenedURLs.add(url);
                    this.pathURLs.add(url);
                }
            }
        }

        private interface FieldReader {
            Object read(Class<?> type, Object instance, String name) throws NoSuchFieldException;
        }
    }

    private static class JvmDriver extends URLClassLoaderAccess {

        // jvm-driver 9.9.10 cannot initialize on Java 26, and takes the whole JVM down with a SIGSEGV on Java 27
        private static final int LAST_SUPPORTED_JAVA = 25;

        private final Driver driver;
        private final ClassPath classPath;

        private static boolean isSupported() {
            return javaFeatureVersion() <= LAST_SUPPORTED_JAVA;
        }

        protected JvmDriver(URLClassLoader classLoader) {
            super(classLoader);

            try {
                this.driver = Driver.Factory.getNew();
                this.classPath = new ClassPath(classLoader, this::fetchField);
            } catch (Throwable e) {
                throw new IllegalStateException("Unable to access URLClassLoader internals through jvm-driver.", e);
            }
        }

        private Object fetchField(final Class<?> clazz, final Object object, final String name) throws NoSuchFieldException {
            for (Field field : this.driver.getDeclaredFields(clazz)) {
                if (field.getName().equals(name)) {
                    return this.driver.getFieldValue(object, field);
                }
            }
            throw new NoSuchFieldException(name);
        }

        @Override
        public void addURL(@NotNull URL url) {
            this.classPath.add(url);
        }
    }

    /**
     * Accesses using sun.misc.Unsafe, supported on Java 9+.
     *
     * @author Vaishnav Anil (https://github.com/slimjar/slimjar)
     */
    private static class Unsafe extends URLClassLoaderAccess {
        private static final Object UNSAFE;
        private static final Method OBJECT_FIELD_OFFSET_METHOD;
        private static final Method GET_OBJECT_METHOD;

        static {
            Object unsafe;
            Method objectFieldOffsetMethod;
            Method getObjectMethod;
            try {
                Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
                Field unsafeField = unsafeClass.getDeclaredField("theUnsafe");
                unsafeField.setAccessible(true);
                unsafe = unsafeField.get(null);
                objectFieldOffsetMethod = unsafeClass.getMethod("objectFieldOffset", Field.class);
                getObjectMethod = unsafeClass.getMethod("getObject", Object.class, long.class);
            } catch (Throwable t) {
                unsafe = null;
                objectFieldOffsetMethod = null;
                getObjectMethod = null;
            }
            UNSAFE = unsafe;
            OBJECT_FIELD_OFFSET_METHOD = objectFieldOffsetMethod;
            GET_OBJECT_METHOD = getObjectMethod;
        }

        private final ClassPath classPath;

        Unsafe(URLClassLoader classLoader) {
            super(classLoader);

            if (UNSAFE == null)
                throw new IllegalStateException("sun.misc.Unsafe is not available.");

            try {
                this.classPath = new ClassPath(classLoader, Unsafe::fetchField);
            } catch (Throwable e) {
                throw new IllegalStateException("Unable to access URLClassLoader internals through Unsafe.", e);
            }
        }

        private static Object fetchField(final Class<?> clazz, final Object object, final String name) throws NoSuchFieldException {
            Field field = clazz.getDeclaredField(name);
            try {
                long offset = (long) OBJECT_FIELD_OFFSET_METHOD.invoke(UNSAFE, field);
                return GET_OBJECT_METHOD.invoke(UNSAFE, object, offset);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Failed to read field through Unsafe.", e);
            }
        }

        @Override
        public void addURL(@NotNull URL url) {
            this.classPath.add(url);
        }
    }

    private static class Noop extends URLClassLoaderAccess {
        private static final Noop NOT_A_URL_CLASS_LOADER = new Noop("the class loader is not a URLClassLoader");
        private static final Noop UNREACHABLE = new Noop("URLClassLoader#addURL cannot be reached on Java "
                + System.getProperty("java.version")
                + ", starting the JVM with --add-opens java.base/java.net=ALL-UNNAMED makes it reachable");

        private final String reason;

        private Noop(String reason) {
            super(null);
            this.reason = reason;
        }

        @Override
        public void addURL(@NotNull URL url) {
            throw new UnsupportedOperationException("Cannot add " + url + " to the class path: " + this.reason + ".");
        }
    }

}
