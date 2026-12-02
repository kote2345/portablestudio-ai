package com.acestep.mobile;

import android.os.Environment;
import java.io.File;

final class StoragePaths {
    static final String FOLDER="PortableStudioAI";
    static File root(){return new File(Environment.getExternalStorageDirectory(),FOLDER);}
    private StoragePaths(){}
}
