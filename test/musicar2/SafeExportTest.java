package musicar2;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Every test works in its own temporary folder with small synthetic files. Nothing here touches a real music
 * library or the user's Music folder.
 */
class SafeExportTest {

    @TempDir
    Path tmp;

    private Path library;
    private Path music;
    private Path organized;

    @BeforeEach
    void setUp() throws IOException {
        library = Files.createDirectories(tmp.resolve("library"));
        music = Files.createDirectories(tmp.resolve("Music"));
        organized = music.resolve("Organized");
    }

    // ---- success -----------------------------------------------------------------------------------------------

    @Test
    void exportsNumberedCopiesInOrderIntoANewFolder() throws Exception {
        List<SafeExport.Item> items = items(song("b.mp3", "second"), "001 - b.mp3", song("a.mp3", "first"),
                "002 - a.mp3");

        SafeExport.Result result = SafeExport.export(items, organized, neverAsked());

        assertEquals(SafeExport.Outcome.EXPORTED, result.outcome);
        assertEquals(2, result.filesCopied);
        assertNull(result.leftoverPreviousExport);
        assertEquals(Map.of("001 - b.mp3", "second", "002 - a.mp3", "first"), contents(organized));
        assertEquals(Map.of("a.mp3", "first", "b.mp3", "second"), contents(library), "sources unchanged");
        assertNoTemporaryFolders();
    }

    @Test
    void createsTheMusicFolderWhenItDoesNotExist() throws Exception {
        Path missingParent = tmp.resolve("NoMusicYet").resolve("Organized");

        SafeExport.export(items(song("a.mp3", "x"), "001 - a.mp3"), missingParent, neverAsked());

        assertEquals(Map.of("001 - a.mp3", "x"), contents(missingParent));
    }

    @Test
    void replacesANonEmptyExportOnlyAfterConfirmation() throws Exception {
        writeOldExport();
        AtomicInteger askedWith = new AtomicInteger(-1);

        SafeExport.Result result = SafeExport.export(items(song("new.mp3", "new"), "001 - new.mp3"), organized,
                (dest, entries) -> {
                    askedWith.set(entries);
                    return true;
                });

        assertEquals(2, askedWith.get(), "the user is told how many items the folder holds");
        assertEquals(SafeExport.Outcome.EXPORTED, result.outcome);
        assertEquals(Map.of("001 - new.mp3", "new"), contents(organized), "old files are gone, new ones in place");
        assertNoTemporaryFolders();
    }

    @Test
    void replacesAnEmptyExportFolderWithoutAsking() throws Exception {
        Files.createDirectories(organized);

        SafeExport.export(items(song("a.mp3", "x"), "001 - a.mp3"), organized, neverAsked());

        assertEquals(Map.of("001 - a.mp3", "x"), contents(organized));
    }

    // ---- cancellation ------------------------------------------------------------------------------------------

    @Test
    void cancellingChangesNothing() throws Exception {
        writeOldExport();
        List<SafeExport.Item> items = items(song("new.mp3", "new"), "001 - new.mp3");
        Map<String, String> before = contents(tmp);

        SafeExport.Result result = SafeExport.export(items, organized, (dest, entries) -> false);

        assertEquals(SafeExport.Outcome.CANCELLED, result.outcome);
        assertEquals(0, result.filesCopied);
        assertEquals(before, contents(tmp), "no file anywhere in the test folder changed");
    }

    // ---- sources inside the destination ------------------------------------------------------------------------

    @Test
    void refusesASourceInsideTheExportFolderBeforeChangingAnything() throws Exception {
        writeOldExport();
        Path inside = organized.resolve("001 - old.mp3");
        Map<String, String> before = contents(tmp);

        SafeExport.ExportException e = assertThrows(SafeExport.ExportException.class,
                () -> SafeExport.export(items(inside, "001 - old.mp3"), organized, (d, n) -> true));

        assertTrue(e.getMessage().contains("inside the export folder"), e.getMessage());
        assertEquals(before, contents(tmp));
    }

    @Test
    void refusesASourceInASubfolderOfTheExportFolder() throws Exception {
        Path nested = Files.createDirectories(organized.resolve("keep").resolve("deeper"));
        Path song = Files.write(nested.resolve("s.mp3"), bytes("s"));
        Map<String, String> before = contents(tmp);

        assertThrows(SafeExport.ExportException.class,
                () -> SafeExport.export(items(song, "001 - s.mp3"), organized, (d, n) -> true));

        assertEquals(before, contents(tmp));
    }

    @Test
    void refusesASourceThatReachesTheExportFolderThroughALink() throws Exception {
        writeOldExport();
        Path link = tmp.resolve("shortcut");
        createDirectoryLink(link, organized);
        Path throughLink = link.resolve("001 - old.mp3");
        Map<String, String> before = contents(organized);

        SafeExport.ExportException e = assertThrows(SafeExport.ExportException.class,
                () -> SafeExport.export(items(throughLink, "001 - old.mp3"), organized, (d, n) -> true));

        assertTrue(e.getMessage().contains("inside the export folder"), e.getMessage());
        assertEquals(before, contents(organized));
    }

    @Test
    void acceptsSourcesInFoldersWithSimilarButDifferentNames() throws Exception {
        writeOldExport();
        Path a = Files.write(Files.createDirectories(music.resolve("Organized2")).resolve("a.mp3"), bytes("a"));
        Path b = Files.write(Files.createDirectories(music.resolve("Organized-old")).resolve("b.mp3"), bytes("b"));
        Path c = Files.write(Files.createDirectories(music.resolve("Organized backup")).resolve("c.mp3"), bytes("c"));

        SafeExport.export(items(a, "001 - a.mp3", b, "002 - b.mp3", c, "003 - c.mp3"), organized, (d, n) -> true);

        assertEquals(Map.of("001 - a.mp3", "a", "002 - b.mp3", "b", "003 - c.mp3", "c"), contents(organized));
        assertTrue(Files.exists(a) && Files.exists(b) && Files.exists(c), "neighbouring folders untouched");
    }

    // ---- copy failures -----------------------------------------------------------------------------------------

    @Test
    void aCopyFailureKeepsThePreviousExportAndRemovesTheTemporaryFolder() throws Exception {
        writeOldExport();
        Map<String, String> before = contents(organized);
        AtomicInteger copies = new AtomicInteger();
        FakeOps ops = new FakeOps();
        ops.onCopy = (source, target) -> {
            if (copies.incrementAndGet() == 2) {
                throw new IOException("disk full (simulated)");
            }
            SafeExport.REAL.copy(source, target);
        };

        SafeExport.ExportException e = assertThrows(SafeExport.ExportException.class,
                () -> SafeExport.export(threeSongs(), organized, (d, n) -> true, ops));

        assertTrue(e.getMessage().contains("disk full (simulated)"), e.getMessage());
        assertTrue(e.getMessage().contains("The previous export was not changed."), e.getMessage());
        assertNull(e.recoveryPath());
        assertEquals(before, contents(organized));
        assertNoTemporaryFolders();
    }

    @Test
    void anIncompleteCopyIsDetectedBeforeAnythingIsReplaced() throws Exception {
        writeOldExport();
        Map<String, String> before = contents(organized);
        FakeOps ops = new FakeOps();
        ops.onCopy = (source, target) -> Files.write(target, bytes("trunc")); // shorter than the source

        SafeExport.ExportException e = assertThrows(SafeExport.ExportException.class,
                () -> SafeExport.export(items(song("long.mp3", "a much longer song"), "001 - long.mp3"),
                        organized, (d, n) -> true, ops));

        assertTrue(e.getMessage().contains("incomplete copy"), e.getMessage());
        assertEquals(before, contents(organized));
        assertNoTemporaryFolders();
    }

    @Test
    void aFirstExportThatFailsLeavesNoFolderBehind() throws Exception {
        FakeOps ops = new FakeOps();
        ops.onCopy = (source, target) -> {
            throw new IOException("read error (simulated)");
        };

        assertThrows(SafeExport.ExportException.class,
                () -> SafeExport.export(threeSongs(), organized, neverAsked(), ops));

        assertFalse(Files.exists(organized));
        assertNoTemporaryFolders();
    }

    // ---- replacement failures and recovery ---------------------------------------------------------------------

    @Test
    void whenThePreviousExportCannotBeMovedAsideItStaysUnchanged() throws Exception {
        writeOldExport();
        Map<String, String> before = contents(organized);
        FakeOps ops = new FakeOps();
        ops.onMove = (source, target) -> {
            if (source.equals(organized)) {
                throw new IOException("folder in use (simulated)");
            }
            SafeExport.REAL.move(source, target);
        };

        SafeExport.ExportException e = assertThrows(SafeExport.ExportException.class,
                () -> SafeExport.export(threeSongs(), organized, (d, n) -> true, ops));

        assertTrue(e.getMessage().contains("The previous export was not changed."), e.getMessage());
        assertEquals(before, contents(organized));
        assertNoTemporaryFolders();
    }

    @Test
    void whenTheNewExportCannotBePutInPlaceThePreviousOneIsRestored() throws Exception {
        writeOldExport();
        Map<String, String> before = contents(organized);
        FakeOps ops = new FakeOps();
        ops.onMove = (source, target) -> {
            if (source.getFileName().toString().startsWith(SafeExport.STAGING_PREFIX)) {
                throw new IOException("rename refused (simulated)");
            }
            SafeExport.REAL.move(source, target);
        };

        SafeExport.ExportException e = assertThrows(SafeExport.ExportException.class,
                () -> SafeExport.export(threeSongs(), organized, (d, n) -> true, ops));

        assertTrue(e.getMessage().contains("The previous export was restored."), e.getMessage());
        assertNull(e.recoveryPath());
        assertEquals(before, contents(organized));
        assertNoTemporaryFolders();
    }

    @Test
    void whenRestoringAlsoFailsTheErrorNamesWhereThePreviousExportIsKept() throws Exception {
        writeOldExport();
        Map<String, String> before = contents(organized);
        FakeOps ops = new FakeOps();
        ops.onMove = (source, target) -> {
            String name = source.getFileName().toString();
            if (name.startsWith(SafeExport.STAGING_PREFIX) || name.startsWith(SafeExport.PREVIOUS_PREFIX)) {
                throw new IOException("rename refused (simulated)");
            }
            SafeExport.REAL.move(source, target);
        };

        SafeExport.ExportException e = assertThrows(SafeExport.ExportException.class,
                () -> SafeExport.export(threeSongs(), organized, (d, n) -> true, ops));

        Path kept = e.recoveryPath();
        assertNotNull(kept);
        assertTrue(e.getMessage().contains(kept.toString()), e.getMessage());
        assertEquals(before, contents(kept), "the previous export is complete in the named folder");
        assertFalse(Files.exists(organized));
        assertEquals(List.of(kept.getFileName().toString()), temporaryFolders(),
                "only the named recovery folder remains; the new export's temporary folder is removed");
    }

    @Test
    void aPreviousExportThatCannotBeDeletedCompletelyIsReported() throws Exception {
        writeOldExport();
        FakeOps ops = new FakeOps();
        ops.onDelete = path -> {
            if (path.getFileName().toString().equals("002 - old.mp3")) {
                throw new IOException("file locked (simulated)");
            }
            SafeExport.REAL.delete(path);
        };

        SafeExport.Result result = SafeExport.export(items(song("new.mp3", "new"), "001 - new.mp3"), organized,
                (d, n) -> true, ops);

        assertEquals(SafeExport.Outcome.EXPORTED, result.outcome);
        assertEquals(Map.of("001 - new.mp3", "new"), contents(organized));
        assertNotNull(result.leftoverPreviousExport);
        assertTrue(Files.exists(result.leftoverPreviousExport.resolve("002 - old.mp3")));
    }

    // ---- links and junctions -----------------------------------------------------------------------------------

    @Test
    void refusesAnExportFolderThatIsALinkOrJunction() throws Exception {
        Path elsewhere = Files.createDirectories(tmp.resolve("elsewhere"));
        Files.write(elsewhere.resolve("precious.mp3"), bytes("keep me"));
        createDirectoryLink(organized, elsewhere);

        SafeExport.ExportException e = assertThrows(SafeExport.ExportException.class,
                () -> SafeExport.export(threeSongs(), organized, (d, n) -> true));

        assertTrue(e.getMessage().contains("link, a junction or a file"), e.getMessage());
        assertEquals(Map.of("precious.mp3", "keep me"), contents(elsewhere));
    }

    @Test
    void replacingAnExportNeverDeletesWhatALinkInsideItPointsTo() throws Exception {
        writeOldExport();
        Path elsewhere = Files.createDirectories(tmp.resolve("elsewhere"));
        Files.write(elsewhere.resolve("precious.mp3"), bytes("keep me"));
        createDirectoryLink(organized.resolve("linked"), elsewhere);

        SafeExport.export(items(song("new.mp3", "new"), "001 - new.mp3"), organized, (d, n) -> true);

        assertEquals(Map.of("001 - new.mp3", "new"), contents(organized));
        assertEquals(Map.of("precious.mp3", "keep me"), contents(elsewhere), "the link's target is untouched");
        assertNoTemporaryFolders();
    }

    // ---- validation --------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"001 - a/b.mp3", "001 - a\\b.mp3", "001 - a:b.mp3", "001 - why?.mp3", "..", " ",
            "con.mp3", "001 - ends with dot.", "001 - tab\there.mp3"})
    void refusesNamesThatAreNotPlainFileNamesBeforeChangingAnything(String name) throws Exception {
        writeOldExport();
        Path source = song("a.mp3", "x");
        Map<String, String> before = contents(tmp);

        SafeExport.ExportException e = assertThrows(SafeExport.ExportException.class,
                () -> SafeExport.export(items(source, name), organized, (d, n) -> true));

        assertTrue(e.getMessage().contains("Nothing was changed."), e.getMessage());
        assertEquals(before, contents(tmp));
    }

    @Test
    void refusesTwoSongsWithTheSameFileName() throws Exception {
        assertThrows(SafeExport.ExportException.class, () -> SafeExport.export(
                items(song("a.mp3", "a"), "001 - Song.mp3", song("b.mp3", "b"), "001 - SONG.mp3"), organized,
                neverAsked()));
        assertFalse(Files.exists(organized));
    }

    @Test
    void refusesAMissingSourceBeforeChangingAnything() throws Exception {
        writeOldExport();
        Map<String, String> before = contents(tmp);

        SafeExport.ExportException e = assertThrows(SafeExport.ExportException.class, () -> SafeExport.export(
                items(library.resolve("deleted.mp3"), "001 - deleted.mp3"), organized, (d, n) -> true));

        assertTrue(e.getMessage().contains("no longer exists"), e.getMessage());
        assertEquals(before, contents(tmp));
    }

    // ---- helpers -----------------------------------------------------------------------------------------------

    /** Writes a previous export with two files. */
    private void writeOldExport() throws IOException {
        Files.createDirectories(organized);
        Files.write(organized.resolve("001 - old.mp3"), bytes("old one"));
        Files.write(organized.resolve("002 - old.mp3"), bytes("old two"));
    }

    private List<SafeExport.Item> threeSongs() throws IOException {
        return items(song("1.mp3", "one"), "001 - one.mp3", song("2.mp3", "two"), "002 - two.mp3",
                song("3.mp3", "three"), "003 - three.mp3");
    }

    private Path song(String name, String content) throws IOException {
        return Files.write(library.resolve(name), bytes(content));
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static List<SafeExport.Item> items(Object... pairs) {
        List<SafeExport.Item> list = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) {
            list.add(new SafeExport.Item((Path) pairs[i], (String) pairs[i + 1]));
        }
        return list;
    }

    private static SafeExport.Confirmation neverAsked() {
        return (dest, entries) -> {
            throw new AssertionError("the user must not be asked here");
        };
    }

    /** Relative path to content of every regular file under root; links are listed, never followed. */
    private static Map<String, String> contents(Path root) throws IOException {
        Map<String, String> map = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.collect(Collectors.toList())) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                if (Files.isSymbolicLink(p) || isJunction(p)) {
                    map.put(rel, "<link>");
                } else if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    map.put(rel, new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
                }
            }
        }
        return map;
    }

    private static boolean isJunction(Path p) throws IOException {
        return Files.readAttributes(p, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS)
                .isOther();
    }

    private List<String> temporaryFolders() throws IOException {
        try (Stream<Path> list = Files.list(music)) {
            return list.map(p -> p.getFileName().toString())
                    .filter(n -> n.startsWith(".musicar-"))
                    .collect(Collectors.toList());
        }
    }

    private void assertNoTemporaryFolders() throws IOException {
        assertEquals(List.of(), temporaryFolders(), "no temporary folder of the export is left behind");
    }

    /** A Windows directory junction (no special rights needed), or a symbolic link elsewhere. */
    private static void createDirectoryLink(Path link, Path target) throws Exception {
        if (System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows")) {
            Process p = new ProcessBuilder(Arrays.asList("cmd", "/c", "mklink", "/J", link.toString(),
                    target.toAbsolutePath().toString())).redirectErrorStream(true).start();
            assertTrue(p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0, "mklink /J failed");
        } else {
            Files.createSymbolicLink(link, target.toAbsolutePath());
        }
    }

    interface IoBiConsumer {
        void accept(Path a, Path b) throws IOException;
    }

    interface IoConsumer {
        void accept(Path a) throws IOException;
    }

    /** Real file operations, with any of them replaceable to simulate a failure. */
    static final class FakeOps implements SafeExport.FileOps {
        IoBiConsumer onCopy = SafeExport.REAL::copy;
        IoBiConsumer onMove = SafeExport.REAL::move;
        IoConsumer onDelete = SafeExport.REAL::delete;

        @Override
        public void copy(Path source, Path target) throws IOException {
            onCopy.accept(source, target);
        }

        @Override
        public void move(Path source, Path target) throws IOException {
            onMove.accept(source, target);
        }

        @Override
        public void delete(Path path) throws IOException {
            onDelete.accept(path);
        }
    }

    @Test
    void theRealOperationsNeverOverwrite() throws Exception {
        Path a = song("a.mp3", "a");
        Path b = song("b.mp3", "b");
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> SafeExport.REAL.copy(a, b));
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> SafeExport.REAL.move(a, b));
        assertArrayEquals(bytes("b"), Files.readAllBytes(b));
    }
}
