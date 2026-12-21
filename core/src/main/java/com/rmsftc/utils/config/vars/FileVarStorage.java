package com.rmsftc.utils.config.vars;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A {@link VarStorage} backed by one human-readable text file: the
 * on-robot persistence for tuning. Swap it for
 * {@link InMemoryVarStorage} in ftcsim/tests and nothing else changes.
 *
 * <p>Format (tab-separated, backslash-escaped, sorted by var name so
 * the file diffs cleanly):
 *
 * <pre>
 * # FTCUtils variables v1
 * var    Max speed   double  1       0.6
 * change Max speed   1735689600000   shlok   DASHBOARD   1   0.8   1   0.6
 * </pre>
 *
 * <p>A {@code var} line is name, type tag, value-present flag, encoded
 * value; each following {@code change} line is one provenance entry
 * (name, epoch millis, actor, source, old-present, old, new-present,
 * new) in the var's type. Saves are atomic: the new snapshot is
 * written to a temp file in the same directory and renamed over the
 * old one, so a power cut mid-save leaves either the old file or the
 * new one, never half of each. A missing file loads as null (nothing
 * saved yet); a malformed file throws {@link IOException} naming the
 * line. Uses only {@code java.io} so it runs on the Control Hub's
 * API 24 runtime.
 */
public class FileVarStorage implements VarStorage {
    static final String HEADER = "# FTCUtils variables v1";

    private final File file;

    public FileVarStorage(File file) {
        if (file == null) {
            throw new IllegalArgumentException("file must not be null");
        }
        this.file = file;
    }

    public FileVarStorage(String path) {
        this(new File(path));
    }

    public File getFile() {
        return file;
    }

    @Override
    public String describe() {
        return "file " + file.getPath();
    }

    @Override
    public synchronized VarSnapshot load() throws IOException {
        if (!file.exists()) {
            return null;
        }
        List<StoredVar> stored = new ArrayList<>();
        // The var whose change lines are being read, rebuilt as they come.
        String currentName = null;
        String currentType = null;
        String currentValue = null;
        List<StoredVarChange> currentHistory = null;
        boolean sawHeader = false;
        int lineNumber = 0;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isEmpty()) {
                    continue;
                }
                if (!sawHeader) {
                    if (!HEADER.equals(line)) {
                        throw malformed(lineNumber,
                                "expected header '" + HEADER + "'");
                    }
                    sawHeader = true;
                    continue;
                }
                if (line.startsWith("#")) {
                    continue;
                }
                String[] fields = line.split("\t", -1);
                if ("var".equals(fields[0])) {
                    if (fields.length != 5) {
                        throw malformed(lineNumber, "var line needs 5 fields");
                    }
                    if (currentName != null) {
                        stored.add(new StoredVar(currentName, currentType,
                                currentValue, currentHistory));
                    }
                    currentName = unescape(fields[1], lineNumber);
                    currentType = unescape(fields[2], lineNumber);
                    currentValue = present(fields[3], lineNumber)
                            ? unescape(fields[4], lineNumber) : null;
                    currentHistory = new ArrayList<>();
                } else if ("change".equals(fields[0])) {
                    if (fields.length != 9) {
                        throw malformed(lineNumber, "change line needs 9 fields");
                    }
                    String name = unescape(fields[1], lineNumber);
                    if (currentName == null || !currentName.equals(name)) {
                        throw malformed(lineNumber, "change line for '" + name
                                + "' does not follow its var line");
                    }
                    long timestamp;
                    try {
                        timestamp = Long.parseLong(fields[2]);
                    } catch (NumberFormatException e) {
                        throw malformed(lineNumber,
                                "bad timestamp '" + fields[2] + "'");
                    }
                    VarChangeSource source;
                    try {
                        source = VarChangeSource.valueOf(fields[4]);
                    } catch (IllegalArgumentException e) {
                        throw malformed(lineNumber,
                                "unknown source '" + fields[4] + "'");
                    }
                    currentHistory.add(new StoredVarChange(
                            unescape(fields[3], lineNumber), timestamp, source,
                            present(fields[5], lineNumber)
                                    ? unescape(fields[6], lineNumber) : null,
                            present(fields[7], lineNumber)
                                    ? unescape(fields[8], lineNumber) : null));
                } else {
                    throw malformed(lineNumber, "unknown line kind '" + fields[0] + "'");
                }
            }
        }
        if (!sawHeader) {
            // An empty file is "nothing saved", same as a missing one:
            // someone touched the path before first save.
            return null;
        }
        if (currentName != null) {
            stored.add(new StoredVar(currentName, currentType,
                    currentValue, currentHistory));
        }
        try {
            return new VarSnapshot(stored);
        } catch (IllegalArgumentException e) {
            throw new IOException("Malformed variables file " + file.getPath()
                    + ": " + e.getMessage(), e);
        }
    }

    @Override
    public synchronized void save(VarSnapshot snapshot) throws IOException {
        if (snapshot == null) {
            throw new IllegalArgumentException("snapshot must not be null");
        }
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Cannot create directory " + parent.getPath());
        }
        File temp = new File(parent, file.getName() + ".tmp");
        try {
            try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(temp), StandardCharsets.UTF_8))) {
                writer.write(HEADER);
                writer.write('\n');
                for (StoredVar stored : snapshot.storedVars()) {
                    writer.write("var\t");
                    writer.write(escape(stored.getName()));
                    writer.write('\t');
                    writer.write(escape(stored.getType()));
                    writer.write('\t');
                    writer.write(stored.getEncodedValue() == null ? "0\t" : "1\t");
                    if (stored.getEncodedValue() != null) {
                        writer.write(escape(stored.getEncodedValue()));
                    }
                    writer.write('\n');
                    for (StoredVarChange change : stored.getHistory()) {
                        writer.write("change\t");
                        writer.write(escape(stored.getName()));
                        writer.write('\t');
                        writer.write(Long.toString(change.getTimestampMillis()));
                        writer.write('\t');
                        writer.write(escape(change.getActor()));
                        writer.write('\t');
                        writer.write(change.getSource().name());
                        writer.write('\t');
                        writer.write(change.getEncodedOldValue() == null ? "0\t" : "1\t");
                        if (change.getEncodedOldValue() != null) {
                            writer.write(escape(change.getEncodedOldValue()));
                        }
                        writer.write('\t');
                        writer.write(change.getEncodedNewValue() == null ? "0\t" : "1\t");
                        if (change.getEncodedNewValue() != null) {
                            writer.write(escape(change.getEncodedNewValue()));
                        }
                        writer.write('\n');
                    }
                }
            }
            if (!temp.renameTo(file)) {
                // Some filesystems refuse to rename over an existing
                // file; fall back to delete-then-rename.
                if (file.exists() && !file.delete()) {
                    throw new IOException("Cannot replace " + file.getPath());
                }
                if (!temp.renameTo(file)) {
                    throw new IOException("Cannot move " + temp.getPath()
                            + " to " + file.getPath());
                }
            }
        } catch (IOException e) {
            // Best effort: never leave the temp file behind.
            temp.delete();
            throw e;
        }
    }

    @Override
    public synchronized void clear() throws IOException {
        if (file.exists() && !file.delete()) {
            throw new IOException("Cannot delete " + file.getPath());
        }
    }

    private IOException malformed(int lineNumber, String problem) {
        return new IOException("Malformed variables file " + file.getPath()
                + " line " + lineNumber + ": " + problem);
    }

    private boolean present(String flag, int lineNumber) throws IOException {
        if ("1".equals(flag)) {
            return true;
        }
        if ("0".equals(flag)) {
            return false;
        }
        throw malformed(lineNumber, "present flag must be 0 or 1, was '" + flag + "'");
    }

    static String escape(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\': out.append("\\\\"); break;
                case '\t': out.append("\\t"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                default: out.append(c);
            }
        }
        return out.toString();
    }

    private String unescape(String value, int lineNumber) throws IOException {
        if (value.indexOf('\\') < 0) {
            return value;
        }
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\\') {
                out.append(c);
                continue;
            }
            if (++i >= value.length()) {
                throw malformed(lineNumber, "dangling backslash");
            }
            switch (value.charAt(i)) {
                case '\\': out.append('\\'); break;
                case 't': out.append('\t'); break;
                case 'n': out.append('\n'); break;
                case 'r': out.append('\r'); break;
                default:
                    throw malformed(lineNumber,
                            "unknown escape '\\" + value.charAt(i) + "'");
            }
        }
        return out.toString();
    }
}
