# MusiCar

A Java Swing desktop utility that puts music files in a fixed order for older car stereos.

Many older car stereos ignore tags and play the files on a CD, USB stick or SD card by file name or by the order they were written. MusiCar lets you choose the songs, set their order by hand or shuffle it, and export copies with numbered names, so the stereo plays them in that order.

<p align="center">
  <img src="docs/main-window.png" width="760" alt="MusiCar main window. The music library on the left lists three MP3 files. The Add and Shuffle buttons are in the middle. On the right, the selected songs are numbered 001 to 003, with Up, Down and Remove buttons, a field to edit the song name and a green Export to Organized Folder button.">
</p>

## What it does

- Loads MP3, WMA, WAV, FLAC and M4A files from a folder you choose.
- Builds the playlist one song at a time, or shuffles it until you like the order.
- Moves songs up or down, removes them and edits the name each copy will get.
- Exports copies named `001 - …`, `002 - …` to `Music/Organized` in your user folder. The original files are never changed, and no external tools are needed.

<p align="center">
  <img src="docs/export-result.png" width="560" alt="File explorer showing the Organized folder with three files named 001, 002 and 003 followed by the song titles.">
</p>

## How the export protects your files

1. **It checks first.** Before anything changes, MusiCar checks that every song still exists and that every new name is a valid file name with no duplicates. It refuses songs chosen from inside `Music/Organized`, including through a link or a Windows junction. It also refuses an `Organized` folder that is itself a link, a junction or a file.
2. **It asks before replacing.** If `Organized` already holds files, MusiCar asks first. **Cancel** is the default, and cancelling changes nothing.
3. **It builds the new export separately.** The copies go into a new temporary folder next to `Organized`. MusiCar then checks that every expected file is there with the right size.
4. **It replaces the old export only at the end.** The old `Organized` folder is renamed aside, and the new one is renamed into place. Only then is the old one deleted. Deleting it never follows a link or junction inside it.
5. **It reports failures as they are.**
   - If a copy fails, the temporary folder is removed and the previous export is untouched.
   - If the new folder cannot be put in place, the previous export is renamed back.
   - If that also fails, the message names the folder that still holds the previous export.

<p align="center">
  <img src="docs/replace-confirmation.png" width="518" alt="Dialog titled Replace the export folder? It says the export folder already exists, gives its path and says it contains 2 items. It asks whether to replace everything in it and says the current contents are kept until the new export is complete. The buttons are Replace and Cancel; Cancel has the focus.">
  <img src="docs/refused-source-inside.png" width="523" alt="Dialog titled Export failed. It says the song is inside the export folder, which the export replaces, gives the song's path, and says to choose the songs from another folder and that nothing was changed.">
</p>

The switch in step 4 is two renames in the same folder. It is not atomic: for a moment between the two, `Organized` does not exist. A rename can fail if another program has a file in the folder open; MusiCar then stops and keeps the previous export, as described above.

## Build from source

You need **JDK 11 or later**. With [Maven](https://maven.apache.org/):

```sh
mvn verify                                    # compile and run the tests
java -jar target/musicar-2.1.0-SNAPSHOT.jar   # start the application
```

Without Maven, on Windows: `compile.bat`, then `run.bat`. On any platform:

```sh
javac -encoding UTF-8 -d build/classes -sourcepath src src/musicar2/*.java src/org/netbeans/lib/awtextra/*.java
java -cp build/classes:src musicar2.FramePrincipal
```

On Windows, use `;` instead of `:` in the classpath. The `src` folder stays on the classpath because the images load from it.

## Tests

`test/musicar2/SafeExportTest.java` has 30 JUnit 5 tests. Each one runs in its own temporary folder with small synthetic files. They cover:

- a successful export, and replacing an export after confirmation;
- cancelling without any change;
- songs inside the export folder, in a subfolder of it, or reached through a link or junction;
- folders with similar but different names (`Organized2`, `Organized-old`, `Organized backup`);
- a failed copy and an incomplete copy;
- each step of the replacement failing, and the previous export being kept or restored;
- links and junctions inside an old export, whose targets must stay untouched;
- invalid or duplicate file names;
- removing the temporary folders the export created, and only those.

`.github/workflows/build.yml` runs `mvn verify` with Java 11 and 21 on Ubuntu and Windows for every push to `main` and every pull request.

## Compatibility

| Area | Status |
|---|---|
| Build and tests | `mvn verify` passes, 30 of 30 tests, with JDK 21 and JDK 26 on Windows 11. The code is compiled for Java 11 (`--release 11`). Checked on 16 December 2026. Java 11 itself and Linux are covered by the CI workflow, not by a local run. |
| Prebuilt files | None in the repository. See [docs/BINARIES.md](docs/BINARIES.md). |
| Operating systems | Built and used on Windows 11. Not tested by hand on macOS or Linux, although the code uses only the standard Java library. |
| Car stereos | Depends on the stereo. MusiCar helps when a stereo plays files by name; a stereo that sorts by tags or by write date may ignore the numbering. |

## Project layout

- `src/musicar2/FramePrincipal.java`: the window and the playlist
- `src/musicar2/SafeExport.java`: the export (checks, temporary folder, replacement, clean-up)
- `src/org/netbeans/lib/awtextra/`: a small AbsoluteLayout implementation, so the project builds outside an IDE
- `src/Images/`: background image and icon
- `test/`: the tests
- `pom.xml`, `compile.bat`, `run.bat`: build files
- `docs/`: screenshots and the [notes on prebuilt files](docs/BINARIES.md)

## History

The first version renamed files with numeric prefixes and changed their creation dates with the NirCmd tool, because some stereos sort by creation date. The current version only copies and renames files in Java.

## Limitations

- The export runs on the window's thread, so with many large files the window does not respond until the export finishes.
- On Linux and macOS the exported folder may be readable only by your user account, because it starts as a private temporary folder (not checked by hand).
- Possible next steps: drag-and-drop ordering, ordering by tags, and limits on folder size and track count for particular stereos.

## Author

Marco Gudiño Rodriguez · [Portfolio](https://tabtomg.vercel.app/) · [LinkedIn](https://www.linkedin.com/in/tabtomg)
