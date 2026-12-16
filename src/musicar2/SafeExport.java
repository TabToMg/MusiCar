package musicar2;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Exports a playlist to a destination folder without deleting the previous export first.
 *
 * <ol>
 *   <li>Validate every source file, every target name and the destination, and refuse a source inside the
 *       destination, or a destination that is a link, a junction or a file.</li>
 *   <li>Ask before replacing a non-empty destination. Nothing has been changed before this point.</li>
 *   <li>Copy everything into a new temporary folder next to the destination, created by and owned by this export.</li>
 *   <li>Check that the temporary folder holds exactly the expected files, each with its source's size.</li>
 *   <li>Rename the previous export aside, rename the new folder into place, then delete the previous export.</li>
 * </ol>
 *
 * If step 3, 4 or 5 fails, the temporary folder is removed and the previous export stays where it was, or is renamed
 * back. If renaming it back also fails, the exception names the folder where it remains.
 *
 * The switch in step 5 is two renames inside one parent folder. It is not atomic: between the two renames the
 * destination briefly does not exist. Deleting the previous export never follows links or junctions inside it.
 */
public final class SafeExport {

    /** Prefix of the temporary folder that holds the new export until it is complete. */
    static final String STAGING_PREFIX = ".musicar-new-";
    /** Prefix of the folder that holds the previous export while the new one is put in place. */
    static final String PREVIOUS_PREFIX = ".musicar-previous-";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> RESERVED_WINDOWS_NAMES = new HashSet<>(List.of(
            "con", "prn", "aux", "nul",
            "com1", "com2", "com3", "com4", "com5", "com6", "com7", "com8", "com9",
            "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9"));

    private SafeExport() {
    }

    /** One file to export: its source and the file name it gets in the destination. */
    public static final class Item {
        final Path source;
        final String targetName;

        public Item(Path source, String targetName) {
            this.source = Objects.requireNonNull(source, "source");
            this.targetName = Objects.requireNonNull(targetName, "targetName");
        }
    }

    /** Asks whether a non-empty destination may be replaced. Returning false cancels the export. */
    public interface Confirmation {
        boolean confirmReplace(Path destination, int existingEntries);
    }

    public enum Outcome { EXPORTED, CANCELLED }

    /** The result of an export that did not fail. */
    public static final class Result {
        public final Outcome outcome;
        public final Path destination;
        public final int filesCopied;
        /**
         * Set only when the new export is in place but the previous one could not be deleted completely:
         * the folder where what is left of it remains. Null otherwise.
         */
        public final Path leftoverPreviousExport;

        Result(Outcome outcome, Path destination, int filesCopied, Path leftoverPreviousExport) {
            this.outcome = outcome;
            this.destination = destination;
            this.filesCopied = filesCopied;
            this.leftoverPreviousExport = leftoverPreviousExport;
        }
    }

    /** An export that failed. Unless {@link #recoveryPath()} is set, the previous export is unchanged. */
    public static final class ExportException extends Exception {
        private static final long serialVersionUID = 1L;
        private final transient Path recoveryPath;

        ExportException(String message, Throwable cause, Path recoveryPath) {
            super(message, cause);
            this.recoveryPath = recoveryPath;
        }

        ExportException(String message) {
            this(message, null, null);
        }

        /** The folder that holds the previous export if it could not be put back; null when nothing needs recovering. */
        public Path recoveryPath() {
            return recoveryPath;
        }
    }

    /** File operations used by the export; tests replace them to simulate failures. */
    interface FileOps {
        void copy(Path source, Path target) throws IOException;

        void move(Path source, Path target) throws IOException;

        void delete(Path path) throws IOException;
    }

    /** The real operations. Neither copy nor move ever replaces an existing target. */
    static final FileOps REAL = new FileOps() {
        @Override
        public void copy(Path source, Path target) throws IOException {
            Files.copy(source, target);
        }

        @Override
        public void move(Path source, Path target) throws IOException {
            Files.move(source, target);
        }

        @Override
        public void delete(Path path) throws IOException {
            Files.delete(path);
        }
    };

    public static Result export(List<Item> items, Path destination, Confirmation confirmation) throws ExportException {
        return export(items, destination, confirmation, REAL);
    }

    static Result export(List<Item> items, Path destination, Confirmation confirmation, FileOps ops)
            throws ExportException {
        // 1. Validate. Nothing on disk changes in this step.
        if (items.isEmpty()) {
            throw new ExportException("Add at least one song first.");
        }
        Path dest = destination.toAbsolutePath().normalize();
        Path parent = dest.getParent();
        if (parent == null || dest.getFileName() == null) {
            throw new ExportException("The export folder cannot be the root of a drive.");
        }
        validateTargetNames(items);
        List<Long> sizes = new ArrayList<>();
        List<Path> realSources = new ArrayList<>();
        for (Item item : items) {
            if (!Files.isRegularFile(item.source)) {
                throw new ExportException("This song no longer exists or is not a file:\n" + item.source
                        + "\n\nNothing was changed.");
            }
            try {
                realSources.add(item.source.toRealPath());
                sizes.add(Files.size(item.source));
            } catch (IOException e) {
                throw new ExportException("Could not read this song:\n" + item.source + "\n" + reason(e)
                        + "\n\nNothing was changed.", e, null);
            }
        }

        BasicFileAttributes destAttrs = attributesNoFollow(dest);
        boolean destExists = destAttrs != null;
        if (destExists && (destAttrs.isSymbolicLink() || destAttrs.isOther() || !destAttrs.isDirectory())) {
            throw new ExportException("The export folder is a link, a junction or a file, not a normal folder:\n"
                    + dest + "\n\nMusiCar will not replace it. Nothing was changed.");
        }
        BasicFileAttributes parentAttrs = attributesNoFollow(parent);
        if (parentAttrs != null && !Files.isDirectory(parent)) {
            throw new ExportException("This is not a folder:\n" + parent + "\n\nNothing was changed.");
        }
        Path realDest = realOrProjected(dest);
        for (int i = 0; i < realSources.size(); i++) {
            if (realSources.get(i).startsWith(realDest)) {
                throw new ExportException("This song is inside the export folder, which the export replaces:\n"
                        + items.get(i).source + "\n\nChoose the songs from another folder. Nothing was changed.");
            }
        }

        // 2. Confirm before replacing a non-empty destination.
        int existingEntries = destExists ? countEntries(dest) : 0;
        if (existingEntries > 0 && !confirmation.confirmReplace(dest, existingEntries)) {
            return new Result(Outcome.CANCELLED, dest, 0, null);
        }

        // 3. Copy into a new temporary folder owned by this export, next to the destination.
        boolean createdParent = false;
        Path staging;
        try {
            if (parentAttrs == null) {
                Files.createDirectories(parent);
                createdParent = true;
            }
            staging = Files.createTempDirectory(parent, STAGING_PREFIX);
        } catch (IOException e) {
            throw new ExportException("Could not create a temporary folder in:\n" + parent + "\n" + reason(e)
                    + "\n\nNothing was changed.", e, null);
        }

        try {
            for (Item item : items) {
                ops.copy(item.source, staging.resolve(item.targetName));
            }
            // 4. Check that exactly the expected files are there, each with its source's size.
            verifyStaging(staging, items, sizes);
        } catch (IOException e) {
            String cleanup = removeOwned(staging, ops);
            removeIfCreatedAndEmpty(parent, createdParent);
            throw new ExportException("The new export could not be prepared:\n" + reason(e) + "\n\n"
                    + (destExists ? "The previous export was not changed." : "Nothing was exported.") + cleanup, e,
                    null);
        }

        // 5. Put the new export in place.
        if (!destExists) {
            try {
                ops.move(staging, dest);
            } catch (IOException e) {
                String cleanup = removeOwned(staging, ops);
                removeIfCreatedAndEmpty(parent, createdParent);
                throw new ExportException("The new export could not be moved to:\n" + dest + "\n" + reason(e)
                        + "\n\nNothing was exported." + cleanup, e, null);
            }
            return new Result(Outcome.EXPORTED, dest, items.size(), null);
        }

        Path previous;
        try {
            previous = newSiblingName(parent, PREVIOUS_PREFIX);
            ops.move(dest, previous);
        } catch (IOException e) {
            String cleanup = removeOwned(staging, ops);
            throw new ExportException("The previous export could not be moved aside, so it was not replaced:\n"
                    + reason(e) + "\n\nThe previous export was not changed." + cleanup, e, null);
        }
        try {
            ops.move(staging, dest);
        } catch (IOException e) {
            try {
                ops.move(previous, dest);
            } catch (IOException restoreFailure) {
                e.addSuppressed(restoreFailure);
                String cleanup = removeOwned(staging, ops);
                throw new ExportException("The new export could not be put in place, and the previous export could"
                        + " not be moved back.\n\nThe previous export is complete and safe in:\n" + previous
                        + "\nRename that folder to \"" + dest.getFileName() + "\" to restore it." + cleanup, e,
                        previous);
            }
            String cleanup = removeOwned(staging, ops);
            throw new ExportException("The new export could not be put in place:\n" + reason(e)
                    + "\n\nThe previous export was restored." + cleanup, e, null);
        }

        // The new export is in place; the previous one is no longer needed.
        String leftover = removeOwned(previous, ops);
        return new Result(Outcome.EXPORTED, dest, items.size(), leftover.isEmpty() ? null : previous);
    }

    private static void validateTargetNames(List<Item> items) throws ExportException {
        Set<String> seen = new HashSet<>();
        for (Item item : items) {
            String name = item.targetName;
            String problem = targetNameProblem(name);
            if (problem != null) {
                throw new ExportException("This song name cannot be used as a file name:\n\"" + name + "\"\n"
                        + problem + "\n\nEdit the name and try again. Nothing was changed.");
            }
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                throw new ExportException("Two songs would get the same file name:\n\"" + name
                        + "\"\n\nEdit one of the names and try again. Nothing was changed.");
            }
        }
    }

    /** Why a name cannot be a plain file name on Windows, macOS or Linux; null when it can. */
    static String targetNameProblem(String name) {
        if (name.trim().isEmpty()) {
            return "The name is empty.";
        }
        if (name.length() > 255) {
            return "The name is longer than 255 characters.";
        }
        if (name.equals(".") || name.equals("..")) {
            return "The name is reserved.";
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 32 || "<>:\"/\\|?*".indexOf(c) >= 0) {
                return "It contains a character that is not allowed in file names: < > : \" / \\ | ? * or a control"
                        + " character.";
            }
        }
        if (name.endsWith(" ") || name.endsWith(".")) {
            return "It ends with a space or a dot.";
        }
        int dot = name.indexOf('.');
        String base = (dot >= 0 ? name.substring(0, dot) : name).trim().toLowerCase(Locale.ROOT);
        if (RESERVED_WINDOWS_NAMES.contains(base)) {
            return "The name is reserved on Windows.";
        }
        return null;
    }

    private static void verifyStaging(Path staging, List<Item> items, List<Long> sizes) throws IOException {
        int found = countEntries(staging);
        if (found != items.size()) {
            throw new IOException("expected " + items.size() + " files in the new export, found " + found);
        }
        for (int i = 0; i < items.size(); i++) {
            Path copy = staging.resolve(items.get(i).targetName);
            if (!Files.isRegularFile(copy, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("missing copy: " + items.get(i).targetName);
            }
            long size = Files.size(copy);
            if (size != sizes.get(i)) {
                throw new IOException("incomplete copy: " + items.get(i).targetName + " has " + size
                        + " bytes instead of " + sizes.get(i));
            }
        }
    }

    /**
     * Deletes a folder this export owns. Links and junctions inside it are removed as links: their targets are never
     * entered. Returns an empty string on success, or a sentence for the user naming what was left.
     */
    static String removeOwned(Path root, FileOps ops) {
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    if (!dir.equals(root) && (attrs.isOther() || attrs.isSymbolicLink())) {
                        ops.delete(dir); // a junction or a directory link: remove the link only
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    ops.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                    if (failure != null) {
                        throw failure;
                    }
                    ops.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
            return "";
        } catch (NoSuchFileException e) {
            return Files.exists(root, LinkOption.NOFOLLOW_LINKS) ? leftoverSentence(root, e) : "";
        } catch (IOException e) {
            return leftoverSentence(root, e);
        }
    }

    private static String leftoverSentence(Path root, IOException e) {
        return "\n\nA temporary folder could not be removed completely (" + reason(e) + "):\n" + root;
    }

    private static void removeIfCreatedAndEmpty(Path parent, boolean created) {
        if (created) {
            try {
                Files.deleteIfExists(parent);
            } catch (IOException ignored) {
                // Not empty or in use: leaving an empty Music folder behind is harmless.
            }
        }
    }

    private static Path newSiblingName(Path parent, String prefix) throws IOException {
        for (int attempt = 0; attempt < 100; attempt++) {
            Path candidate = parent.resolve(prefix + Long.toUnsignedString(RANDOM.nextLong(), 36));
            if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
                return candidate;
            }
        }
        throw new IOException("could not find a free temporary name in " + parent);
    }

    private static int countEntries(Path dir) {
        int n = 0;
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir)) {
            for (Path ignored : entries) {
                n++;
            }
        } catch (IOException e) {
            return Integer.MAX_VALUE; // unreadable: treat as non-empty, so the user is asked
        }
        return n;
    }

    private static BasicFileAttributes attributesNoFollow(Path path) throws ExportException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException e) {
            throw new ExportException("Could not read:\n" + path + "\n" + reason(e) + "\n\nNothing was changed.", e,
                    null);
        }
    }

    /** The real path of an existing path, or of its nearest existing ancestor with the rest appended. */
    private static Path realOrProjected(Path path) throws ExportException {
        Path existing = path;
        Path rest = null;
        while (existing != null && !Files.exists(existing)) {
            Path name = existing.getFileName();
            rest = rest == null ? name : name.resolve(rest);
            existing = existing.getParent();
        }
        if (existing == null) {
            return path;
        }
        try {
            Path real = existing.toRealPath();
            return rest == null ? real : real.resolve(rest).normalize();
        } catch (IOException e) {
            throw new ExportException("Could not read:\n" + existing + "\n" + reason(e) + "\n\nNothing was changed.",
                    e, null);
        }
    }

    private static String reason(IOException e) {
        String message = e.getMessage();
        String kind = e.getClass().getSimpleName().replace("Exception", "");
        return message == null || message.isEmpty() ? kind : kind + ": " + message;
    }
}
