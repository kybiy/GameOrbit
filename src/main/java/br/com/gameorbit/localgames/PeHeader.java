package br.com.gameorbit.localgames;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;

/**
 * Reads only the Windows subsystem of a portable executable (a few hundred bytes of its header):
 * graphical programs are candidates for games, console programs (command-line tools, servers) are not.
 */
public final class PeHeader {
    public enum Subsystem { GUI, CONSOLE, OTHER, NOT_PE }

    private PeHeader() {}

    public static Subsystem subsystem(Path exe) {
        try (RandomAccessFile f = new RandomAccessFile(exe.toFile(), "r")) {
            if (f.length() < 0x40) return Subsystem.NOT_PE;
            byte[] dos = new byte[0x40];
            f.readFully(dos);
            if (dos[0] != 'M' || dos[1] != 'Z') return Subsystem.NOT_PE;
            long pe = ByteBuffer.wrap(dos, 0x3C, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() & 0xFFFFFFFFL;
            if (pe < 0x40 || pe > f.length() - 0x60) return Subsystem.NOT_PE;
            f.seek(pe);
            byte[] hdr = new byte[4 + 20 + 70];
            f.readFully(hdr);
            if (hdr[0] != 'P' || hdr[1] != 'E' || hdr[2] != 0 || hdr[3] != 0) return Subsystem.NOT_PE;
            // Subsystem is at offset 68 of the optional header, for PE32 and PE32+ alike.
            int sub = ByteBuffer.wrap(hdr, 4 + 20 + 68, 2).order(ByteOrder.LITTLE_ENDIAN).getShort() & 0xFFFF;
            return switch (sub) {
                case 2 -> Subsystem.GUI;
                case 3 -> Subsystem.CONSOLE;
                default -> Subsystem.OTHER;
            };
        } catch (IOException | RuntimeException e) {
            return Subsystem.NOT_PE;
        }
    }
}
