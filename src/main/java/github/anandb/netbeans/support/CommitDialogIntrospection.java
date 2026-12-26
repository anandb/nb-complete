package github.anandb.netbeans.support;

import java.io.File;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;

import github.anandb.netbeans.support.CommitMessageSupport.DiffScope;

/**
 * Reflection-based introspection of NetBeans' Git/Mercurial commit panels.
 * Walks superclass hierarchies to read fields and invoke zero-arg getters,
 * normalizes the commit table's file map/collection/array into included files,
 * and classifies Git's selected diff filter. Pure JDK reflection + support,
 * no Swing component construction or Lookup calls.
 */
public final class CommitDialogIntrospection {

    private static final Logger LOG = Logger.from(CommitDialogIntrospection.class);

    public record TableFiles(List<File> includedFiles, File sampleFile) {
    }

    private CommitDialogIntrospection() {
    }

    public static File extractRepositoryRoot(Object commitPanel) {
        Object repo = readField(commitPanel, "repository");
        if (repo instanceof File file) {
            return file;
        }
        Object fromGetter = invokeZeroArg(commitPanel, "getRepository");
        if (fromGetter instanceof File file) {
            return file;
        }
        Object root = readField(commitPanel, "root");
        return root instanceof File file ? file : null;
    }

    public static DiffScope extractGitDiffScope(Object commitPanel) {
        Object filter = invokeZeroArg(commitPanel, "getSelectedFilter");
        if (filter == null) {
            return DiffScope.AUTO;
        }
        Object idObj = invokeZeroArg(filter, "getID");
        if (!(idObj instanceof String id) || id.isBlank()) {
            return DiffScope.AUTO;
        }
        String upper = id.toUpperCase(Locale.ROOT);
        if (upper.contains("INDEX")) {
            return DiffScope.STAGED_ONLY;
        }
        if (upper.contains("WORKING")) {
            return DiffScope.WORKING_TREE;
        }
        return DiffScope.AUTO;
    }

    public static TableFiles extractCommitTableFiles(Object commitPanel) {
        Object table = invokeZeroArg(commitPanel, "getCommitTable");
        if (table == null) {
            table = readField(commitPanel, "commitTable");
        }
        if (table == null) {
            return new TableFiles(null, null);
        }
        Object rawFiles = invokeZeroArg(table, "getCommitFiles");
        if (rawFiles == null) {
            return new TableFiles(null, null);
        }
        if (rawFiles instanceof Map<?, ?> map) {
            List<File> included = new ArrayList<>();
            File sample = null;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                File file = extractFile(entry.getKey());
                if (file != null && sample == null) {
                    sample = file;
                }
                if (file != null && !isExcludedOption(entry.getValue())) {
                    included.add(file);
                }
            }
            return new TableFiles(List.copyOf(included), sample);
        }
        if (rawFiles instanceof Collection<?> col) {
            List<File> included = new ArrayList<>();
            File sample = null;
            for (Object item : col) {
                File file = extractFile(item);
                if (file != null && sample == null) {
                    sample = file;
                }
                if (file != null && !isExcludedNode(item)) {
                    included.add(file);
                }
            }
            return new TableFiles(List.copyOf(included), sample);
        }
        if (rawFiles.getClass().isArray()) {
            int len = Array.getLength(rawFiles);
            List<File> included = new ArrayList<>(len);
            File sample = null;
            for (int i = 0; i < len; i++) {
                Object item = Array.get(rawFiles, i);
                File file = extractFile(item);
                if (file != null && sample == null) {
                    sample = file;
                }
                if (file != null && !isExcludedNode(item)) {
                    included.add(file);
                }
            }
            return new TableFiles(List.copyOf(included), sample);
        }
        return new TableFiles(null, null);
    }

    private static boolean isExcludedNode(Object item) {
        if (item == null || item instanceof File) {
            return false;
        }
        Object option = invokeZeroArg(item, "getCommitOptions");
        return option != null && isExcludedOption(option);
    }

    private static File extractFile(Object node) {
        if (node == null) {
            return null;
        }
        if (node instanceof File file) {
            return file;
        }
        Object value = invokeZeroArg(node, "getFile");
        return value instanceof File file ? file : null;
    }

    private static boolean isExcludedOption(Object option) {
        if (option == null) {
            return true;
        }
        if (option instanceof Enum<?> e && "EXCLUDE".equals(e.name())) {
            return true;
        }
        for (Class<?> k = option.getClass(); k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField("EXCLUDE");
                if (Modifier.isStatic(f.getModifiers())) {
                    f.setAccessible(true);
                    if (f.get(null) == option) {
                        return true;
                    }
                }
            } catch (NoSuchFieldException ignored) {
                // Keep walking superclass hierarchy.
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
                LOG.log(Level.FINE, "Could not inspect EXCLUDE constant: {0}", ex.getMessage());
                break;
            }
        }
        return "EXCLUDE".equalsIgnoreCase(String.valueOf(option).strip());
    }

    /** Reads a declared field by walking the target's superclass hierarchy, or null when absent. */
    public static Object readField(Object target, String fieldName) {
        if (target == null) {
            return null;
        }
        for (Class<?> k = target.getClass(); k != null; k = k.getSuperclass()) {
            try {
                Field field = k.getDeclaredField(fieldName);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                // Keep walking superclass hierarchy.
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
                LOG.log(Level.FINE, "Could not read field {0} on {1}: {2}",
                        new Object[] {fieldName, target.getClass().getName(), ex.getMessage()});
                return null;
            }
        }
        return null;
    }

    /** Invokes a declared zero-arg method by walking the target's superclass hierarchy, or null when absent. */
    public static Object invokeZeroArg(Object target, String methodName) {
        if (target == null) {
            return null;
        }
        for (Class<?> k = target.getClass(); k != null; k = k.getSuperclass()) {
            try {
                Method method = k.getDeclaredMethod(methodName);
                method.setAccessible(true);
                return method.invoke(target);
            } catch (NoSuchMethodException ignored) {
                // Keep walking superclass hierarchy.
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
                LOG.log(Level.FINE, "Could not invoke {0}() on {1}: {2}",
                        new Object[] {methodName, target.getClass().getName(), ex.getMessage()});
                return null;
            }
        }
        return null;
    }
}
