package com.macapkinfo.parse;

/** API Level → Android 版本名。 */
public final class SdkCatalog {

    private static final String[] NAMES = {
            "", "Android 1.0", "Android 1.1", "Android 1.5 Cupcake", "Android 1.6 Donut",
            "Android 2.0 Eclair", "Android 2.0.1 Eclair", "Android 2.1 Eclair", "Android 2.2 Froyo",
            "Android 2.3 Gingerbread", "Android 2.3.3 Gingerbread", "Android 3.0 Honeycomb",
            "Android 3.1 Honeycomb", "Android 3.2 Honeycomb", "Android 4.0 Ice Cream Sandwich",
            "Android 4.0.3 Ice Cream Sandwich", "Android 4.1 Jelly Bean", "Android 4.2 Jelly Bean",
            "Android 4.3 Jelly Bean", "Android 4.4 KitKat", "Android 4.4W KitKat Watch",
            "Android 5.0 Lollipop", "Android 5.1 Lollipop", "Android 6.0 Marshmallow",
            "Android 7.0 Nougat", "Android 7.1 Nougat", "Android 8.0 Oreo", "Android 8.1 Oreo",
            "Android 9 Pie", "Android 10", "Android 11", "Android 12", "Android 12L",
            "Android 13", "Android 14", "Android 15", "Android 16"
    };

    private SdkCatalog() {
    }

    public static String name(int api) {
        if (api >= 1 && api < NAMES.length) {
            return NAMES[api];
        }
        return api > 0 ? "Android (API " + api + ")" : "未声明";
    }

    /** 输入可能是 "21"、"24"、"R" 或 "12" 等，输出 "21 (Android 5.0 Lollipop)"。 */
    public static String describe(String raw) {
        if (raw == null || raw.length() == 0) {
            return "";
        }
        try {
            int api = Integer.parseInt(raw.trim());
            return api + " (" + name(api) + ")";
        } catch (NumberFormatException e) {
            return raw;
        }
    }
}
