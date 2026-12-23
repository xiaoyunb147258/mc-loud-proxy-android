package com.mc.agent;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** 读取 assets 中的文件。 */
public final class Assets {
    private Assets() { }

    public static String read(Context ctx, String name) {
        try {
            InputStream is = ctx.getAssets().open(name);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            is.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }
}
