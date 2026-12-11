package br.com.gameorbit.localgames;

import com.sun.jna.Native;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

import java.nio.file.Path;
import java.util.Locale;

/** Version resources through {@code version.dll} (read only, in process). Any failure yields {@link ExecutableMetadata#EMPTY}. */
public final class WindowsMetadataReader implements ExecutableMetadata.Reader {
    private interface VersionDll extends StdCallLibrary {
        VersionDll I = Native.load("version", VersionDll.class, W32APIOptions.UNICODE_OPTIONS);

        int GetFileVersionInfoSizeW(String file, IntByReference handle);

        boolean GetFileVersionInfoW(String file, int handle, int len, Pointer data);

        boolean VerQueryValueW(Pointer block, String subBlock, PointerByReference buffer, IntByReference len);
    }

    @Override public ExecutableMetadata read(Path exe) {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) return ExecutableMetadata.EMPTY;
        try {
            String file = exe.toString();
            int size = VersionDll.I.GetFileVersionInfoSizeW(file, new IntByReference());
            if (size <= 0 || size > 4 * 1024 * 1024) return ExecutableMetadata.EMPTY;
            Memory block = new Memory(size);
            if (!VersionDll.I.GetFileVersionInfoW(file, 0, size, block)) return ExecutableMetadata.EMPTY;
            String[] languages = languages(block);
            for (String lang : languages) {
                String product = query(block, lang, "ProductName");
                String company = query(block, lang, "CompanyName");
                String description = query(block, lang, "FileDescription");
                String original = query(block, lang, "OriginalFilename");
                ExecutableMetadata m = new ExecutableMetadata(product, company, description, original);
                if (!m.isEmpty()) return m;
            }
        } catch (LinkageError | RuntimeException e) {
            // no version.dll or a malformed resource: the executable simply has no metadata
        }
        return ExecutableMetadata.EMPTY;
    }

    private static String[] languages(Pointer block) {
        PointerByReference buf = new PointerByReference();
        IntByReference len = new IntByReference();
        if (VersionDll.I.VerQueryValueW(block, "\\VarFileInfo\\Translation", buf, len) && len.getValue() >= 4) {
            Pointer p = buf.getValue();
            int lang = p.getShort(0) & 0xFFFF, page = p.getShort(2) & 0xFFFF;
            return new String[]{String.format("%04x%04x", lang, page), "040904b0", "040904e4"};
        }
        return new String[]{"040904b0", "040904e4"};
    }

    private static String query(Pointer block, String lang, String name) {
        PointerByReference buf = new PointerByReference();
        IntByReference len = new IntByReference();
        if (!VersionDll.I.VerQueryValueW(block, "\\StringFileInfo\\" + lang + "\\" + name, buf, len) || len.getValue() <= 0) return "";
        Pointer p = buf.getValue();
        return p == null ? "" : p.getWideString(0);
    }
}
