package com.badshun.notifylink;

import android.content.res.Configuration;

record Palette(int bg, int surface, int text, int muted, int outline, int primary, int onPrimary,
               int blue, int blueInk, int green, int greenInk, int amber, int amberInk, int red, int redInk,
               boolean dark) {
    static Palette current(Configuration configuration) {
        boolean dark = (configuration.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (dark) return new Palette(0xFF15191F, 0xFF20262F, 0xFFF0F3FA, 0xFFB2BBC9, 0xFF3B4553,
                0xFFB4CEF5, 0xFF172F4C, 0xFF26374B, 0xFFBDD3F5, 0xFF1A3932, 0xFFA9E3C8,
                0xFF392E1B, 0xFFF1D298, 0xFF412825, 0xFFFFB8AF, true);
        return new Palette(0xFFF5F7FA, 0xFFFFFFFF, 0xFF202832, 0xFF5D6979, 0xFFD8DFE9,
                0xFF405D81, 0xFFFFFFFF, 0xFFE7EDF5, 0xFF405A78, 0xFFE0F0E9, 0xFF216249,
                0xFFF4EBDD, 0xFF745723, 0xFFF9E8E5, 0xFF9B4037, false);
    }
}
