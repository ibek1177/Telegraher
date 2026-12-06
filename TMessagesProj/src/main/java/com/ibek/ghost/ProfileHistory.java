package com.ibek.ghost;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.text.TextUtils;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;

/**
 * Журнал смен имени, юзернейма и аватарки у людей, с которыми есть переписка или которые в контактах.
 * Ведётся с момента установки: при каждом обновлении профиля сравниваем с последним известным состоянием.
 */
public class ProfileHistory {

    public static final int TYPE_NAME = 0;
    public static final int TYPE_USERNAME = 1;
    public static final int TYPE_PHOTO = 2;

    public static class Entry {
        public long userId;
        public int date;
        public int type;
        public String oldValue;
        public String newValue;
        public String photoPath; // сохранённая копия старой аватарки (если была в кэше)
    }

    public static class Person {
        public long userId;
        public int lastDate;
        public int count;
    }

    private static class Db extends SQLiteOpenHelper {
        Db() {
            super(ApplicationLoader.applicationContext, "ghost_profile_history.db", null, 1);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE changes (account INTEGER, uid INTEGER, date INTEGER, type INTEGER, old_v TEXT, new_v TEXT, photo TEXT)");
            db.execSQL("CREATE INDEX changes_uid ON changes(account, uid)");
            db.execSQL("CREATE TABLE last (account INTEGER, uid INTEGER, name TEXT, username TEXT, photo_id INTEGER, PRIMARY KEY(account, uid))");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        }
    }

    private static Db db;

    private static synchronized SQLiteDatabase db() {
        if (db == null) {
            db = new Db();
        }
        return db.getWritableDatabase();
    }

    private static boolean tracked(int account, TLRPC.User user) {
        if (user == null || user.id == 0 || user.bot || user.self || UserObject.isDeleted(user) || UserObject.isReplyUser(user) || user.id == 777000) {
            return false;
        }
        if (user.id == UserConfig.getInstance(account).getClientUserId()) {
            return false;
        }
        MessagesController mc = MessagesController.getInstance(account);
        return UserObject.isContact(user) || mc.dialogs_dict.get(user.id) != null;
    }

    private static String fullName(String first, String last) {
        String f = first == null ? "" : first.trim();
        String l = last == null ? "" : last.trim();
        return (f + " " + l).trim();
    }

    private static String usernameOf(TLRPC.User user) {
        if (!TextUtils.isEmpty(user.username)) {
            return user.username;
        }
        if (user.usernames != null) {
            for (TLRPC.TL_username u : user.usernames) {
                if (u != null && u.active && !TextUtils.isEmpty(u.username)) {
                    return u.username;
                }
            }
        }
        return "";
    }

    private static long photoId(TLRPC.UserProfilePhoto p) {
        return p == null || p instanceof TLRPC.TL_userProfilePhotoEmpty ? 0 : p.photo_id;
    }

    /** Полный объект пользователя пришёл с сервера (не из кэша). Имя у контактов — твоё, его не сравниваем. */
    public static void onUser(int account, TLRPC.User oldUser, TLRPC.User user) {
        if (user == null || user.min || !tracked(account, oldUser != null ? oldUser : user)) {
            return;
        }
        String name = UserObject.isContact(user) ? null : fullName(user.first_name, user.last_name);
        observe(account, user.id, name, usernameOf(user), photoId(user.photo), oldUser != null ? oldUser.photo : null);
    }

    /** updateUserName: здесь всегда настоящее имя человека, даже у контактов */
    public static void onNameUpdate(int account, TLRPC.User current, String first, String last, ArrayList<TLRPC.TL_username> usernames) {
        if (current == null || !tracked(account, current)) {
            return;
        }
        String username = "";
        if (usernames != null) {
            for (TLRPC.TL_username u : usernames) {
                if (u != null && u.active && !TextUtils.isEmpty(u.username)) {
                    username = u.username;
                    break;
                }
            }
        }
        observe(account, current.id, fullName(first, last), username, Long.MIN_VALUE, null);
    }

    public static void onPhotoUpdate(int account, TLRPC.User current, TLRPC.UserProfilePhoto newPhoto) {
        if (current == null || !tracked(account, current)) {
            return;
        }
        observe(account, current.id, null, null, photoId(newPhoto), current.photo);
    }

    /** Последнее известное состояние в памяти, чтобы не ходить в базу на каждое обновление пользователя */
    private static final java.util.concurrent.ConcurrentHashMap<String, Object[]> memory = new java.util.concurrent.ConcurrentHashMap<>();

    /** null / Long.MIN_VALUE — поле неизвестно в этом наблюдении, не трогаем */
    private static void observe(int account, long uid, String name, String username, long photoId, TLRPC.UserProfilePhoto oldPhoto) {
        Object[] mem = memory.get(account + "_" + uid);
        if (mem != null) {
            boolean same = (name == null || name.equals(mem[0])) && (username == null || username.equals(mem[1]))
                    && (photoId == Long.MIN_VALUE || mem[2] != null && photoId == (Long) mem[2]);
            if (same) {
                return;
            }
        }
        final String oldPhotoPath = oldPhoto != null && oldPhoto.photo_small != null
                ? FileLoader.getInstance(account).getPathToAttach(oldPhoto.photo_small, true).getAbsolutePath() : null;
        Utilities.globalQueue.postRunnable(() -> {
            try {
                SQLiteDatabase d = db();
                String lastName = null, lastUsername = null;
                long lastPhoto = Long.MIN_VALUE;
                boolean known = false;
                try (Cursor c = d.rawQuery("SELECT name, username, photo_id FROM last WHERE account=? AND uid=?", new String[]{String.valueOf(account), String.valueOf(uid)})) {
                    if (c.moveToFirst()) {
                        known = true;
                        lastName = c.isNull(0) ? null : c.getString(0);
                        lastUsername = c.isNull(1) ? null : c.getString(1);
                        lastPhoto = c.isNull(2) ? Long.MIN_VALUE : c.getLong(2);
                    }
                }
                int now = (int) (System.currentTimeMillis() / 1000);
                if (known) {
                    if (name != null && lastName != null && !name.equals(lastName)) {
                        insert(d, account, uid, now, TYPE_NAME, lastName, name, null);
                    }
                    if (username != null && lastUsername != null && !username.equals(lastUsername)) {
                        insert(d, account, uid, now, TYPE_USERNAME, lastUsername, username, null);
                    }
                    if (photoId != Long.MIN_VALUE && lastPhoto != Long.MIN_VALUE && photoId != lastPhoto) {
                        insert(d, account, uid, now, TYPE_PHOTO, String.valueOf(lastPhoto), String.valueOf(photoId), copyAvatar(oldPhotoPath, uid, lastPhoto));
                    }
                }
                ContentValues cv = new ContentValues();
                cv.put("account", account);
                cv.put("uid", uid);
                cv.put("name", name != null ? name : lastName);
                cv.put("username", username != null ? username : lastUsername);
                if (photoId != Long.MIN_VALUE) {
                    cv.put("photo_id", photoId);
                } else if (lastPhoto != Long.MIN_VALUE) {
                    cv.put("photo_id", lastPhoto);
                }
                d.insertWithOnConflict("last", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                memory.put(account + "_" + uid, new Object[]{cv.getAsString("name"), cv.getAsString("username"), cv.getAsLong("photo_id")});
            } catch (Throwable t) {
                FileLog.e(t);
            }
        });
    }

    private static void insert(SQLiteDatabase d, int account, long uid, int date, int type, String oldV, String newV, String photo) {
        ContentValues cv = new ContentValues();
        cv.put("account", account);
        cv.put("uid", uid);
        cv.put("date", date);
        cv.put("type", type);
        cv.put("old_v", oldV);
        cv.put("new_v", newV);
        cv.put("photo", photo);
        d.insert("changes", null, cv);
    }

    private static String copyAvatar(String path, long uid, long photoId) {
        if (path == null) {
            return null;
        }
        File src = new File(path);
        if (!src.exists() || src.length() == 0) {
            return null;
        }
        File dir = new File(ApplicationLoader.applicationContext.getFilesDir(), "ghost_avatars");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File dst = new File(dir, uid + "_" + photoId + ".jpg");
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return dst.getAbsolutePath();
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    // ---------------- Чтение для экранов ----------------

    public static ArrayList<Person> people(int account) {
        ArrayList<Person> out = new ArrayList<>();
        try (Cursor c = db().rawQuery("SELECT uid, MAX(date), COUNT(*) FROM changes WHERE account=? GROUP BY uid ORDER BY MAX(date) DESC", new String[]{String.valueOf(account)})) {
            while (c.moveToNext()) {
                Person p = new Person();
                p.userId = c.getLong(0);
                p.lastDate = c.getInt(1);
                p.count = c.getInt(2);
                out.add(p);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return out;
    }

    public static ArrayList<Entry> entries(int account, long uid) {
        ArrayList<Entry> out = new ArrayList<>();
        try (Cursor c = db().rawQuery("SELECT date, type, old_v, new_v, photo FROM changes WHERE account=? AND uid=? ORDER BY date DESC", new String[]{String.valueOf(account), String.valueOf(uid)})) {
            while (c.moveToNext()) {
                Entry e = new Entry();
                e.userId = uid;
                e.date = c.getInt(0);
                e.type = c.getInt(1);
                e.oldValue = c.getString(2);
                e.newValue = c.getString(3);
                e.photoPath = c.getString(4);
                out.add(e);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return out;
    }
}
