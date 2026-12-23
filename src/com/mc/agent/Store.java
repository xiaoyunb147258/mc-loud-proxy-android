package com.mc.agent;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** 本地 SQLite 存配置（不存任何令牌到明文文件以外的地方）。 */
public class Store extends SQLiteOpenHelper {
    private static final String DB = "mcproxy.db";
    private static final int VER = 1;

    public Store(Context c) { super(c, DB, null, VER); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE kv(k TEXT PRIMARY KEY, v TEXT)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int a, int b) { }

    public String get(String k, String def) {
        Cursor c = getReadableDatabase().query("kv", new String[]{"v"}, "k=?",
                new String[]{k}, null, null, null);
        String r = def;
        if (c != null) {
            if (c.moveToFirst()) r = c.getString(0);
            c.close();
        }
        return r;
    }

    public void set(String k, String v) {
        ContentValues cv = new ContentValues();
        cv.put("k", k);
        cv.put("v", v == null ? "" : v);
        getWritableDatabase().insertWithOnConflict("kv", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }
}
