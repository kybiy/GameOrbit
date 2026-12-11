package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.storage.BreakdownCategory;
import br.com.gameorbit.storage.StorageBreakdown;
import br.com.gameorbit.storage.StorageMeasurement;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

/** The numbers on a card: gross figures refer to the whole folder, exclusive ones are named, partial ones are lower bounds. */
class StorageSizeTextTest {
    private static final LocalizationService EN = new LocalizationService(LanguagePreference.EN_US);
    private static final LocalizationService PT = new LocalizationService(LanguagePreference.PT_BR);
    private static final long GIB = 1L << 30;

    private static StorageMeasurement m(long logical, long disk) {
        return new StorageMeasurement("folder:x", "C:\\x", "C:\\", logical, disk, true, 10, StorageMeasurement.Source.DISK_WALK, Instant.now(),
                StorageMeasurement.Accuracy.EXACT, StorageMeasurement.Status.MEASURED, "");
    }

    private static StorageBreakdown.Line line(long net, long gross, StorageBreakdown.Kind kind) {
        return new StorageBreakdown.Line(BreakdownCategory.APPLICATIONS, "X", Path.of("C:\\x"), net, gross, kind, Instant.now());
    }

    @Test
    void anUnnettedFolderShowsAllocatedAndLogicalOfTheSameFiles() {
        assertEquals("8.0 GiB on disk · 10.0 GiB logical", StorageSizeText.describe(EN, line(8 * GIB, 8 * GIB, StorageBreakdown.Kind.MEASURED), m(10 * GIB, 8 * GIB), true));
        assertEquals("8.0 GiB", StorageSizeText.describe(EN, line(8 * GIB, 8 * GIB, StorageBreakdown.Kind.MEASURED), m(8 * GIB, 8 * GIB), true), "equal: one number");
    }

    @Test
    void aNettedFolderNamesTheExclusivePartAndLabelsTheWholeFolderFigures() {
        // Program Files (x86): 135 GiB logical, 8.7 GiB net of games; the old text paired 8.7 with 135 as if comparable.
        String text = StorageSizeText.describe(EN, line((long) (8.7 * GIB), 130 * GIB, StorageBreakdown.Kind.MEASURED), m(135 * GIB, 130 * GIB), true);
        assertTrue(text.startsWith("Exclusive: 8.7 GiB (121 GiB already counted elsewhere)"), text);
        assertTrue(text.endsWith("whole folder: 130 GiB on disk · 135 GiB logical"), text);
        assertTrue(StorageSizeText.describe(PT, line((long) (8.7 * GIB), 130 * GIB, StorageBreakdown.Kind.MEASURED), m(135 * GIB, 130 * GIB), true).startsWith("Exclusivo: "));
    }

    @Test
    void partialMeasurementsAreWrittenAsLowerBoundsNeverAsExactTotals() {
        String text = StorageSizeText.describe(EN, line(30 * GIB, 30 * GIB, StorageBreakdown.Kind.PARTIAL), m(31 * GIB, 30 * GIB), true);
        assertEquals("at least 30.0 GiB on disk · at least 31.0 GiB logical", text);
        assertTrue(StorageSizeText.describe(PT, line(30 * GIB, 30 * GIB, StorageBreakdown.Kind.PARTIAL), m(31 * GIB, 30 * GIB), true).startsWith("pelo menos"));
    }

    @Test
    void unmeasuredFoldersShowADashNotZero() {
        assertEquals("—", StorageSizeText.describe(EN, line(0, 0, StorageBreakdown.Kind.PENDING), null, false));
    }
}
