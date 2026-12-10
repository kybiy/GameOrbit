package br.com.gameorbit.localgames;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Synthetic installations: tiny PE headers with the wanted subsystem, fake sources and fake version resources. */
final class LocalFixtures {
    private LocalFixtures() {}

    static final int GUI = 2, CONSOLE = 3;

    static Path exe(Path file, int subsystem, int extraBytes) throws IOException {
        Files.createDirectories(file.getParent());
        ByteBuffer b = ByteBuffer.allocate(0x200 + extraBytes).order(ByteOrder.LITTLE_ENDIAN);
        b.put(0, (byte) 'M').put(1, (byte) 'Z');
        b.putInt(0x3C, 0x80);
        b.put(0x80, (byte) 'P').put(0x81, (byte) 'E');
        b.putShort(0x80 + 4 + 20 + 68, (short) subsystem);
        Files.write(file, b.array());
        return file;
    }

    static Path exe(Path file) throws IOException {
        return exe(file, GUI, 0);
    }

    static Path touch(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "x");
        return file;
    }

    static final class FakeSources implements LocalGameSources {
        final List<ShortcutRef> shortcuts = new ArrayList<>();
        final List<UninstallEntry> uninstall = new ArrayList<>();
        final List<Path> folders = new ArrayList<>();

        @Override public List<ShortcutRef> shortcuts() { return shortcuts; }
        @Override public List<UninstallEntry> uninstallEntries() { return uninstall; }
        @Override public List<Path> gameFolders() { return folders; }
    }

    static final class FakeMetadata implements ExecutableMetadata.Reader {
        final Map<Path, ExecutableMetadata> byExe = new HashMap<>();

        FakeMetadata put(Path exe, String product, String company) {
            byExe.put(exe, new ExecutableMetadata(product, company, product, exe.getFileName().toString()));
            return this;
        }

        @Override public ExecutableMetadata read(Path exe) { return byExe.getOrDefault(exe, ExecutableMetadata.EMPTY); }
    }
}
