package org.telegram.messenger;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Musigram: what {@link WaveSound} says about the tracks. Files of the library that are on the phone are measured one by
 * one while it is charging, by {@link MusicMeasureJob}; a track that plays is measured on the way, because its sound is
 * there already. Nothing is ever loaded for this.
 * <p>
 * The results are kept by document in a file of their own, which is deleted on log out. Nothing leaves the phone.
 */
public final class MusicMeasure implements NotificationCenter.NotificationCenterDelegate {

    private static final String KEY = "musigramMeasure";
    /** No sound has come out of the file for so long: it will not, milliseconds. */
    private static final long STUCK = 10_000;
    private static final long WAIT_US = 5_000;

    private static final DispatchQueue queue = new DispatchQueue("musicMeasureQueue", true, android.os.Process.THREAD_PRIORITY_BACKGROUND);
    private static final MusicMeasure[] instances = new MusicMeasure[UserConfig.MAX_ACCOUNT_COUNT];

    static MusicMeasure getInstance(int account) {
        MusicMeasure instance = instances[account];
        if (instance == null) {
            synchronized (MusicMeasure.class) {
                instance = instances[account];
                if (instance == null) {
                    instances[account] = instance = new MusicMeasure(account);
                }
            }
        }
        return instance;
    }

    private final int account;
    private final Helper helper;
    /** By document, NaN for what can not be measured. */
    private final ConcurrentHashMap<Long, Float> energies = new ConcurrentHashMap<>();
    /** Changes on log out. */
    private volatile int generation;
    private volatile boolean ready;
    private boolean started, observing;
    /** When files were looked for, by the clock that is never set; 0 when they were not. */
    private long collected;

    private MusicMeasure(int account) {
        this.account = account;
        helper = new Helper(ApplicationLoader.applicationContext, nameOf(account));
    }

    private static String nameOf(int account) {
        return "musigram_sound_" + account + ".db";
    }

    /* the setting, one for all accounts */

    public static boolean isOn() {
        return MessagesController.getGlobalMainSettings().getBoolean(KEY, true);
    }

    /** What is measured already stays and is used. */
    public static void setOn(boolean on) {
        MessagesController.getGlobalMainSettings().edit().putBoolean(KEY, on).apply();
        if (!on) {
            MusicMeasureJob.cancel();
            return;
        }
        for (MusicMeasure measure : instances) {
            if (measure != null) {
                measure.collected = 0;
                measure.collect();
            }
        }
    }

    /* what is known */

    /** NaN when the file is not measured. From any thread. */
    float energyOf(long documentId) {
        final Float energy = energies.get(documentId);
        return energy == null ? Float.NaN : energy;
    }

    /** For the user to see that it works. */
    public static final class Stats {
        /** Measured tracks, those of them with a tempo, those that can not be measured, and those that wait for the charger. */
        public int measured, withTempo, failed, waiting;
        /** Seconds for a file on average, 0 when none was measured from a file. */
        public double seconds;
    }

    public static void loadStats(int account, Utilities.Callback<Stats> callback) {
        queue.postRunnable(() -> {
            final Stats stats = new Stats();
            try {
                final SQLiteDatabase database = getInstance(account).helper.getWritableDatabase();
                try (Cursor cursor = database.rawQuery("SELECT COUNT(energy), IFNULL(SUM(tempo > 0), 0), COUNT(*), IFNULL(AVG(took), 0) / 1000.0 FROM sounds WHERE version = " + WaveSound.VERSION, null)) {
                    if (cursor.moveToFirst()) {
                        stats.measured = cursor.getInt(0);
                        stats.withTempo = cursor.getInt(1);
                        stats.failed = cursor.getInt(2) - stats.measured;
                        stats.seconds = cursor.getDouble(3);
                    }
                }
                try (Cursor cursor = database.rawQuery("SELECT COUNT(*) FROM waiting", null)) {
                    stats.waiting = cursor.moveToFirst() ? cursor.getInt(0) : 0;
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
            AndroidUtilities.runOnUIThread(() -> callback.run(stats));
        });
    }

    /** @param took milliseconds, 0 when the track was playing @param expected the generation the sound was taken in */
    private void save(long documentId, WaveSound.Result result, long took, int expected) {
        if (expected != generation) {
            return;
        }
        energies.put(documentId, result == null ? Float.NaN : result.energy);
        final ContentValues values = new ContentValues();
        values.put("document", documentId);
        values.put("version", WaveSound.VERSION);
        if (result != null) {
            values.put("tempo", result.tempo);
            values.put("confidence", result.confidence);
            values.put("energy", result.energy);
        }
        if (took > 0) {
            values.put("took", took);
        }
        final SQLiteDatabase database = helper.getWritableDatabase();
        database.replaceOrThrow("sounds", null, values);
        database.delete("waiting", "document = " + documentId, null);
    }

    /* the track that plays */

    /** What takes the sound of a track that begins to play; null when there is nothing to find out. */
    static WaveSound.Cutter listenTo(MessageObject track) {
        if (!track.isMusic() || track.getDocument() == null || track.getDocument().access_hash == 0 || !isOn()) {
            return null;
        }
        final MusicMeasure measure = getInstance(track.currentAccount);
        final long documentId = track.getDocument().id;
        final double duration = track.getDuration();
        if (!measure.ready || !Float.isNaN(measure.energyOf(documentId)) || !WaveSound.canMeasure(duration)) {
            return null;
        }
        final int generation = measure.generation;
        final WaveSound sound = new WaveSound(duration);
        return new WaveSound.Cutter(duration, (part, samples, sampleRate, last) -> queue.postRunnable(() -> {
            try {
                sound.add(part, samples, samples.length, sampleRate);
                if (last) {
                    measure.save(documentId, sound.finish(), 0, generation);
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }));
    }

    /* files that wait for the charger */

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        collect();
    }

    /** Looks for files of the library that are on the phone and not measured. Hidden music is left alone. */
    private void collect() {
        if (!ready || !isOn() || collected != 0 && SystemClock.elapsedRealtime() - collected < WaveWeights.CURRENT.measureEvery) {
            return;
        }
        collected = SystemClock.elapsedRealtime();
        final ArrayList<MessageObject> tracks = new ArrayList<>(), ofProfile = new ArrayList<>();
        MusicController.getInstance(account).takeKnown(tracks, ofProfile);
        final HashSet<Long> hidden = MusicWave.getInstance(account).getHiddenIds();
        tracks.removeIf(track -> hidden.contains(track.getDialogId()));
        tracks.addAll(ofProfile);
        final int currentGeneration = generation;
        queue.postRunnable(() -> {
            if (currentGeneration != generation) {
                return;
            }
            try {
                final MusicStorage.Phone phone = new MusicStorage.Phone();
                final HashSet<Long> found = new HashSet<>();
                final SQLiteDatabase database = helper.getWritableDatabase();
                database.beginTransaction();
                try {
                    database.delete("waiting", null, null);
                    for (MessageObject track : tracks) {
                        if (track.getDocument() == null || track.getDocument().access_hash == 0 || energies.containsKey(track.getDocument().id)
                            || !WaveSound.canMeasure(track.getDuration()) || !phone.has(track) || !found.add(track.getDocument().id)) {
                            continue;
                        }
                        final ContentValues values = new ContentValues();
                        values.put("document", track.getDocument().id);
                        values.put("path", MusicStorage.fileOf(track).getAbsolutePath());
                        values.put("duration", track.getDuration());
                        database.insert("waiting", null, values);
                    }
                    database.setTransactionSuccessful();
                } finally {
                    database.endTransaction();
                }
                if (!found.isEmpty() && isOn()) {
                    MusicMeasureJob.schedule();
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    interface Stop {
        boolean is();
    }

    /**
     * Measures what waits, as long as nothing is in the way. Needs nothing else of the app: it may have been started only
     * for this. Not on the main thread.
     *
     * @return there is something left
     */
    static boolean measureFiles(Stop stop) {
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            if (!ApplicationLoader.applicationContext.getDatabasePath(nameOf(account)).exists()) {
                continue;
            }
            final MusicMeasure measure = getInstance(account);
            final int generation = measure.generation;
            while (generation == measure.generation) {
                long documentId = 0;
                String path = null;
                double duration = 0;
                try (Cursor cursor = measure.helper.getWritableDatabase().rawQuery("SELECT document, path, duration FROM waiting ORDER BY id LIMIT 1", null)) {
                    if (cursor.moveToFirst()) {
                        documentId = cursor.getLong(0);
                        path = cursor.getString(1);
                        duration = cursor.getDouble(2);
                    }
                }
                if (path == null) {
                    break;
                }
                if (!new File(path).isFile()) {
                    measure.helper.getWritableDatabase().delete("waiting", "document = " + documentId, null); // was deleted meanwhile
                    continue;
                }
                final long start = SystemClock.elapsedRealtime();
                WaveSound.Result result = null;
                try {
                    final WaveSound sound = new WaveSound(duration);
                    if (!read(path, duration, sound, stop)) {
                        return isOn();
                    }
                    result = sound.finish();
                } catch (Exception e) {
                    FileLog.e(e); // the phone can not read such files; it may still be heard when it plays
                }
                measure.save(documentId, result, Math.max(1, SystemClock.elapsedRealtime() - start), generation);
            }
        }
        return false;
    }

    /** Charging and cool, and no music and no calls, of other apps either. */
    private static boolean mayMeasure() {
        final Context context = ApplicationLoader.applicationContext;
        final Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (!isOn() || battery == null || battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0
            || battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10. >= WaveWeights.CURRENT.measureHeat) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            final PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_MODERATE) {
                return false;
            }
        }
        final AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        return !audio.isMusicActive() && audio.getMode() == AudioManager.MODE_NORMAL;
    }

    /** @return false when it had to stop */
    private static boolean read(String path, double duration, WaveSound sound, Stop stop) throws IOException {
        if (stop.is() || !mayMeasure()) {
            return false;
        }
        final MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(path);
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount() && format == null; i++) {
                final MediaFormat other = extractor.getTrackFormat(i);
                final String type = other.getString(MediaFormat.KEY_MIME);
                if (type != null && type.startsWith("audio/")) {
                    extractor.selectTrack(i);
                    format = other;
                }
            }
            if (format == null) {
                throw new IOException("no sound in the file");
            }
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            codec.configure(format, null, null, 0);
            codec.start();
            for (int part = 0; part < WaveSound.PARTS; part++) {
                if (part > 0) {
                    if (stop.is() || !mayMeasure()) {
                        return false;
                    }
                    codec.flush();
                }
                readPart(extractor, codec, part, duration, sound);
            }
            return true;
        } finally {
            if (codec != null) {
                codec.release();
            }
            extractor.release();
        }
    }

    private static void readPart(MediaExtractor extractor, MediaCodec codec, int part, double duration, WaveSound sound) throws IOException {
        final long startUs = (long) (WaveSound.start(part, duration) * 1_000_000);
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        MediaFormat format = null;
        float[] block = new float[0], mono = new float[0];
        long taken = 0, heard = SystemClock.elapsedRealtime();
        boolean allRead = false;
        while (true) {
            final int in = allRead ? -1 : codec.dequeueInputBuffer(WAIT_US);
            if (in >= 0) {
                final int size = extractor.readSampleData(codec.getInputBuffer(in), 0);
                allRead = size < 0;
                codec.queueInputBuffer(in, 0, Math.max(0, size), allRead ? 0 : extractor.getSampleTime(), allRead ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                extractor.advance();
            }
            final int out = codec.dequeueOutputBuffer(info, WAIT_US);
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                format = null;
            }
            if (out < 0) {
                if (SystemClock.elapsedRealtime() - heard > STUCK) {
                    throw new IOException("no sound comes out of the file");
                }
                continue;
            }
            heard = SystemClock.elapsedRealtime();
            if (format == null) {
                format = codec.getOutputFormat();
            }
            final int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            final int encoding = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && format.containsKey(MediaFormat.KEY_PCM_ENCODING) ? format.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
            if (encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_FLOAT) {
                throw new IOException("unknown sound " + encoding);
            }
            final boolean floats = encoding == AudioFormat.ENCODING_PCM_FLOAT;
            final ByteBuffer buffer = codec.getOutputBuffer(out).order(ByteOrder.nativeOrder());
            buffer.position(info.offset);
            final int frames = info.size / (floats ? 4 : 2) / channels;
            if (block.length < frames * channels) {
                block = new float[frames * channels];
                mono = new float[frames];
            }
            for (int i = 0; i < frames * channels; i++) {
                block[i] = floats ? buffer.getFloat() : buffer.getShort() / 32768f;
            }
            final boolean end = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            codec.releaseOutputBuffer(out, false);

            final long length = (long) (WaveSound.length(duration) * sampleRate);
            int count = 0;
            // the decoder begins a little before the part
            for (long frame = Math.max(0, (startUs - info.presentationTimeUs) * sampleRate / 1_000_000); frame < frames && taken + count < length; frame++) {
                mono[count++] = WaveSound.mix(block, (int) frame, channels);
            }
            if (count > 0) {
                sound.add(part, mono, count, sampleRate);
                taken += count;
            }
            if (end || taken >= length) {
                return;
            }
        }
    }

    /* the file */

    private static class Helper extends SQLiteOpenHelper {
        Helper(Context context, String name) {
            super(context, name, null, 1);
        }

        @Override
        public void onCreate(SQLiteDatabase database) {
            database.execSQL("CREATE TABLE owner(user INTEGER)");
            // no energy for a file that can not be measured, took is in milliseconds
            database.execSQL("CREATE TABLE sounds(document INTEGER PRIMARY KEY, version INTEGER NOT NULL, tempo REAL, confidence REAL, energy REAL, took INTEGER)");
            database.execSQL("CREATE TABLE waiting(id INTEGER PRIMARY KEY, document INTEGER NOT NULL, path TEXT NOT NULL, duration REAL NOT NULL)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase database, int from, int to) {}
    }

    /** To be called on the main thread when the library is read. */
    void load() {
        if (started) {
            return;
        }
        started = true;
        if (!observing) {
            observing = true;
            NotificationCenter.getInstance(account).addObserver(this, NotificationCenter.musicLibraryUpdated);
            NotificationCenter.getInstance(account).addObserver(this, NotificationCenter.messagePlayingDidStart);
        }
        final int currentGeneration = generation;
        final long userId = UserConfig.getInstance(account).getClientUserId();
        queue.postRunnable(() -> {
            if (currentGeneration != generation) {
                return;
            }
            try {
                final SQLiteDatabase database = helper.getWritableDatabase();
                long owner = 0;
                try (Cursor cursor = database.rawQuery("SELECT user FROM owner", null)) {
                    if (cursor.moveToFirst()) {
                        owner = cursor.getLong(0);
                    }
                }
                if (owner != userId) { // nothing yet, or of someone else
                    for (String table : new String[]{"owner", "sounds", "waiting"}) {
                        database.delete(table, null, null);
                    }
                    database.execSQL("INSERT INTO owner(user) VALUES(" + userId + ")");
                }
                try (Cursor cursor = database.rawQuery("SELECT document, energy FROM sounds WHERE version = " + WaveSound.VERSION, null)) {
                    while (cursor.moveToNext()) {
                        energies.put(cursor.getLong(0), cursor.isNull(1) ? Float.NaN : cursor.getFloat(1));
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (currentGeneration == generation) {
                    ready = true;
                    collect();
                }
            });
        });
    }

    /** On log out. */
    void cleanup() {
        generation++;
        started = ready = false;
        collected = 0;
        energies.clear();
        queue.postRunnable(() -> {
            energies.clear();
            helper.close();
            ApplicationLoader.applicationContext.deleteDatabase(helper.getDatabaseName());
        });
    }
}
