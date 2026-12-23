package com.mc.agent;

import java.io.DataOutputStream;
import java.io.OutputStream;

/** 小工具：输出流写入（供 Upstream 使用）。 */
final class OutputStream0 {
    static void write(OutputStream os, byte[] b) throws java.io.IOException {
        os.write(b);
        os.flush();
        os.close();
    }
}
