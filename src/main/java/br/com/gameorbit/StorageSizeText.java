package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.storage.StorageBreakdown;
import br.com.gameorbit.storage.StorageMeasurement;

/**
 * The size line of a detailed-analysis card. Allocated and logical size always describe the same set of files, the
 * whole folder as walked ("gross"). When part of the folder is already counted elsewhere (a game, a graphics cache or
 * another category inside it) the exclusive contribution is named as such and the whole-folder figures are labelled.
 * A partial walk is a lower bound, so it is written "at least", never as an exact total.
 */
final class StorageSizeText {
    private StorageSizeText() {}

    static String describe(LocalizationService i18n, StorageBreakdown.Line l, StorageMeasurement m, boolean sized) {
        if (!sized) return "—";
        String atLeast = l.kind() == StorageBreakdown.Kind.PARTIAL ? i18n.t("storage.detail.atLeast") + " " : "";
        boolean haveGross = m != null && m.hasSize();
        String gross = !haveGross ? atLeast + StorageView.formatBytes(i18n, l.measuredBytes())
                : m.logicalBytes() != m.diskBytes()
                ? i18n.t("storage.detail.size.gross", atLeast + StorageView.formatBytes(i18n, m.diskBytes()), atLeast + StorageView.formatBytes(i18n, m.logicalBytes()))
                : atLeast + StorageView.formatBytes(i18n, m.diskBytes());
        if (l.bytes() >= l.measuredBytes()) return gross;
        return i18n.t("storage.detail.size.exclusive", atLeast + StorageView.formatBytes(i18n, l.bytes()),
                StorageView.formatBytes(i18n, l.measuredBytes() - l.bytes()), gross);
    }
}
