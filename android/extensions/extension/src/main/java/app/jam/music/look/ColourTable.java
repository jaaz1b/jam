package app.jam.music.look;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes a resource table (resources.arsc) that holds nothing but colours, which Android can lay over an app's own while
 * it runs (ResourcesLoader, Android 11). The format is AOSP's androidfw/ResourceTypes.h: every colour keeps the number it
 * has in the app, and the same qualifiers (night, v31), or it would not take the place of the app's.
 */
public final class ColourTable {
    private static final int CONFIG_SIZE = 64;
    private static final Pattern VERSION = Pattern.compile("v(\\d+)");

    private final String packageName;
    /** values folder -> resource number -> colour */
    private final Map<String, SortedMap<Integer, Integer>> folders = new TreeMap<>();

    public ColourTable(String packageName) {
        this.packageName = packageName;
    }

    /** False when the folder has qualifiers not known here: that colour stays as the patch made it. */
    public boolean put(int id, String folder, int argb) {
        if (config(folder) == null) return false;
        SortedMap<Integer, Integer> colours = folders.get(folder);
        if (colours == null) folders.put(folder, colours = new TreeMap<>());
        colours.put(id, argb);
        return true;
    }

    public boolean isEmpty() {
        return folders.isEmpty();
    }

    /** The table. All the colours have the same package and type, as an app's have. */
    public byte[] bytes() {
        int any = folders.values().iterator().next().firstKey();
        int packageId = any >>> 24;
        int typeId = any >> 16 & 0xFF;
        int entries = 0;
        for (SortedMap<Integer, Integer> colours : folders.values()) entries = Math.max(entries, (colours.lastKey() & 0xFFFF) + 1);

        List<String> types = new ArrayList<>();
        for (int i = 1; i < typeId; i++) types.add("?" + i);
        types.add("color");
        byte[] typeNames = pool(types);
        List<String> keys = new ArrayList<>();
        keys.add("jam");  // the names are never asked for: the numbers count
        byte[] keyNames = pool(keys);

        Out body = new Out();
        Out spec = new Out();
        spec.i8(typeId).i8(0).i16(0).i32(entries);
        for (int i = 0; i < entries; i++) {
            int flags = 0;
            for (Map.Entry<String, SortedMap<Integer, Integer>> folder : folders.entrySet()) {
                if (folder.getValue().containsKey(packageId << 24 | typeId << 16 | i)) flags |= changesWith(folder.getKey());
            }
            spec.i32(flags);
        }
        body.chunk(0x0202, 8, spec);
        for (Map.Entry<String, SortedMap<Integer, Integer>> folder : folders.entrySet()) {
            Out offsets = new Out();
            Out values = new Out();
            for (int i = 0; i < entries; i++) {
                Integer colour = folder.getValue().get(packageId << 24 | typeId << 16 | i);
                offsets.i32(colour == null ? -1 : values.size());
                if (colour != null) values.i16(8).i16(2).i32(0).i16(8).i8(0).i8(0x1C).i32(colour);  // public; #AARRGGBB
            }
            Out type = new Out();
            type.i8(typeId).i8(0).i16(0).i32(entries).i32(8 + 12 + CONFIG_SIZE + offsets.size());
            type.raw(config(folder.getKey())).raw(offsets.bytes()).raw(values.bytes());
            body.chunk(0x0201, 12 + CONFIG_SIZE, type);
        }

        int header = 8 + 4 + 256 + 20;
        Out pack = new Out();
        pack.i32(packageId);
        for (int i = 0; i < 128; i++) pack.i16(i < Math.min(127, packageName.length()) ? packageName.charAt(i) : 0);
        pack.i32(header).i32(types.size()).i32(header + typeNames.length).i32(keys.size()).i32(0);
        pack.raw(typeNames).raw(keyNames).raw(body.bytes());

        Out table = new Out();
        table.i32(1).raw(pool(new ArrayList<String>()));
        table.chunk(0x0200, header - 8, pack);
        Out file = new Out();
        file.chunk(0x0002, 4, table);
        return file.bytes();
    }

    /** A string pool in UTF-16. */
    private static byte[] pool(List<String> texts) {
        Out offsets = new Out();
        Out data = new Out();
        for (String text : texts) {
            offsets.i32(data.size());
            data.i16(text.length());
            for (char c : text.toCharArray()) data.i16(c);
            data.i16(0);
        }
        while (data.size() % 4 != 0) data.i8(0);
        int start = 28 + offsets.size();
        Out pool = new Out();
        pool.i32(texts.size()).i32(0).i32(0).i32(texts.isEmpty() ? 0 : start).i32(0);
        pool.raw(offsets.bytes()).raw(data.bytes());
        Out out = new Out();
        out.chunk(0x0001, 20, pool);
        return out.bytes();
    }

    /** ResTable_config for a values folder; null when a qualifier is not known here. */
    private static byte[] config(String folder) {
        Out out = new Out();
        int uiMode = 0;
        int version = 0;
        String[] parts = folder.split("-");
        for (int i = 1; i < parts.length; i++) {
            Matcher matcher = VERSION.matcher(parts[i]);
            if (parts[i].equals("night")) uiMode = 0x20;
            else if (parts[i].equals("notnight")) uiMode = 0x10;
            else if (matcher.matches()) version = Integer.parseInt(matcher.group(1));
            else return null;
        }
        out.i32(CONFIG_SIZE);
        for (int i = 4; i < 24; i += 4) out.i32(0);  // carrier, language, screen, input, screen size
        out.i16(version).i16(0);
        out.i8(0).i8(uiMode).i16(0);
        while (out.size() < CONFIG_SIZE) out.i8(0);
        return out.bytes();
    }

    private static int changesWith(String folder) {
        return (folder.contains("night") ? 0x1000 : 0) | (VERSION.matcher(folder).find() ? 0x0400 : 0) | 0x40000000;
    }

    /** Little-endian bytes. */
    private static final class Out {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        Out i8(int value) {
            bytes.write(value);
            return this;
        }

        Out i16(int value) {
            return i8(value).i8(value >> 8);
        }

        Out i32(int value) {
            return i16(value).i16(value >> 16);
        }

        Out raw(byte[] more) {
            bytes.write(more, 0, more.length);
            return this;
        }

        /** {@code rest}: the bytes of a header after its first 8; they open {@code content}. */
        void chunk(int type, int rest, Out content) {
            i16(type).i16(8 + rest).i32(8 + content.size()).raw(content.bytes());
        }

        int size() {
            return bytes.size();
        }

        byte[] bytes() {
            return bytes.toByteArray();
        }
    }
}
