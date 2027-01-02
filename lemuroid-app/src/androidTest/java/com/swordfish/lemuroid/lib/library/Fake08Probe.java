package com.swordfish.lemuroid.lib.library;

import com.swordfish.libretrodroid.GLRetroShader;
import com.swordfish.libretrodroid.LibretroDroid;
import com.swordfish.libretrodroid.Variable;
import java.util.Collections;

final class Fake08Probe {
    static void create(String core, String directory) {
        LibretroDroid.create(2, core, directory, directory, new Variable[0],
            new GLRetroShader(LibretroDroid.SHADER_DEFAULT, Collections.emptyMap()), 60f,
            false, false, false, false, null, "en");
    }
}
