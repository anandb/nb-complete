package github.anandb.netbeans.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import github.anandb.netbeans.support.CommitDialogIntrospection.TableFiles;
import github.anandb.netbeans.support.CommitMessageSupport.DiffScope;

class CommitDialogIntrospectionTest {

    public static class BasePanel {
        private final File repository = new File("/repo");

        @SuppressWarnings("unused")
        public String getID() {
            return "git.index";
        }
    }

    public static final class StagedFilter extends BasePanel {
    }

    public static final class MapCommitTable {
        @SuppressWarnings("unused")
        public Map<File, String> getCommitFiles() {
            return Map.of(new File("/repo/A.java"), "INCLUDE",
                    new File("/repo/B.java"), "EXCLUDE");
        }
    }

    public static final class Panel extends BasePanel {
        @SuppressWarnings("unused")
        public StagedFilter getSelectedFilter() {
            return new StagedFilter();
        }

        @SuppressWarnings("unused")
        public MapCommitTable getCommitTable() {
            return new MapCommitTable();
        }
    }

    public static final class CollectionCommitTable {
        @SuppressWarnings("unused")
        public List<Object> getCommitFiles() {
            return List.of(new File("/repo/C.java"), new ExcludedNode());
        }
    }

    public static final class ExcludedNode {
        @SuppressWarnings("unused")
        public File getFile() {
            return new File("/repo/D.java");
        }

        @SuppressWarnings("unused")
        public String getCommitOptions() {
            return "EXCLUDE";
        }
    }

    public static final class CollectionPanel {
        @SuppressWarnings("unused")
        public CollectionCommitTable getCommitTable() {
            return new CollectionCommitTable();
        }
    }

    @Test
    void readsInheritedRepositoryFieldAndInvokesZeroArgMethods() {
        Panel panel = new Panel();
        assertEquals(new File("/repo"), CommitDialogIntrospection.extractRepositoryRoot(panel));
        assertEquals("git.index", CommitDialogIntrospection.invokeZeroArg(
                CommitDialogIntrospection.invokeZeroArg(panel, "getSelectedFilter"), "getID"));
        assertNull(CommitDialogIntrospection.readField(panel, "missing"));
    }

    @Test
    void classifiesSelectedFilterIntoDiffScope() {
        assertEquals(DiffScope.STAGED_ONLY, CommitDialogIntrospection.extractGitDiffScope(new Panel()));
        assertEquals(DiffScope.AUTO, CommitDialogIntrospection.extractGitDiffScope(new Object()));
    }

    @Test
    void normalizesMapAndCollectionCommitTables() {
        Panel panel = new Panel();
        TableFiles fromMap = CommitDialogIntrospection.extractCommitTableFiles(panel);
        assertEquals(List.of(new File("/repo/A.java")), fromMap.includedFiles());
        assertTrue(fromMap.sampleFile() != null);

        TableFiles fromCollection = CommitDialogIntrospection.extractCommitTableFiles(new CollectionPanel());
        assertEquals(List.of(new File("/repo/C.java")), fromCollection.includedFiles());
        assertEquals(new File("/repo/C.java"), fromCollection.sampleFile());
    }
}
