package br.com.gameorbit.localgames;

import java.nio.file.Path;

/** Version resource strings of an executable (empty when it has none). */
public record ExecutableMetadata(String productName, String companyName, String fileDescription, String originalFilename) {
    public static final ExecutableMetadata EMPTY = new ExecutableMetadata("", "", "", "");

    public ExecutableMetadata {
        productName = productName == null ? "" : productName.strip();
        companyName = companyName == null ? "" : companyName.strip();
        fileDescription = fileDescription == null ? "" : fileDescription.strip();
        originalFilename = originalFilename == null ? "" : originalFilename.strip();
    }

    public boolean isEmpty() {
        return productName.isEmpty() && companyName.isEmpty() && fileDescription.isEmpty() && originalFilename.isEmpty();
    }

    /** Reads version resources; replaced by a fake in tests. */
    public interface Reader {
        ExecutableMetadata read(Path exe);
    }
}
