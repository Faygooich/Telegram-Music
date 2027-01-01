package org.telegram.ui.Music;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatPluralString;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MusicJournal;
import org.telegram.messenger.MusicMeasure;
import org.telegram.messenger.MusicWave;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Musigram: the diary, what was played and when, with the songs played most of all on top. */
public class MusicJournalFragment extends MusicFragment {

    private static final int PAGE = 100, TOP = 5;
    /** Tracks of the wave and of the mix to compare them. */
    private static final int ENOUGH = 200;

    private ImageView backButton, metricsButton, clearButton;
    private TextView title;
    private final ArrayList<MusicJournal.Entry> entries = new ArrayList<>();
    private final ArrayList<MusicJournal.Stats> top = new ArrayList<>();
    private boolean loading, loaded, hasMore;

    @Override
    protected void createContent(Context context) {
        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), 0, dp(4), 0);
        backButton = MusicUi.button(context, R.drawable.musigram_back, R.string.MusigramBack, this::finishFragment);
        bar.addView(backButton, LayoutHelper.createLinear(48, 48));
        title = MusicUi.label(context, 20, true);
        title.setText(getString(R.string.MusigramJournal));
        bar.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 8, 0, 0, 0));
        clearButton = MusicUi.button(context, R.drawable.msg_delete, R.string.MusigramJournalClear, this::askClear);
        metricsButton = MusicUi.button(context, R.drawable.msg_stats, R.string.MusigramWaveMetrics, () -> MusicJournal.loadMetrics(currentAccount, metrics -> MusicMeasure.loadStats(currentAccount, sound -> showMetrics(metrics, sound))));
        bar.addView(metricsButton, LayoutHelper.createLinear(48, 48));
        clearButton.setVisibility(View.GONE);
        bar.addView(clearButton, LayoutHelper.createLinear(48, 48));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));
    }

    @Override
    public void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        MusicJournal.loadStats(currentAccount, stats -> {
            top.clear();
            for (int i = 0; i < Math.min(TOP, stats.size()); i++) {
                if (stats.get(i).plays > 1) {
                    top.add(stats.get(i));
                }
            }
            updateList();
        });
        load(true);
    }

    private void load(boolean first) {
        if (loading || !first && !hasMore) {
            return;
        }
        loading = true;
        MusicJournal.load(currentAccount, first ? 0 : entries.get(entries.size() - 1).id, PAGE, page -> {
            loading = false;
            loaded = true;
            if (first) {
                entries.clear();
            }
            entries.addAll(page);
            hasMore = page.size() == PAGE;
            if (clearButton != null) {
                clearButton.setVisibility(entries.isEmpty() ? View.GONE : View.VISIBLE);
            }
            updateList();
        });
    }

    @Override
    protected void onListEnd() {
        load(false);
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        title.setTextColor(MusicUi.text());
        MusicUi.tint(backButton, MusicUi.text());
        MusicUi.tint(metricsButton, MusicUi.text());
        MusicUi.tint(clearButton, MusicUi.text());
    }

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        if (entries.isEmpty()) {
            items.add(loaded ? MusicListView.Item.text(getString(R.string.MusigramJournalEmpty)) : MusicListView.Item.loading());
            return items;
        }
        int group = 1;
        if (!top.isEmpty()) {
            items.add(MusicListView.Item.header(group, getString(R.string.MusigramJournalTop)));
            for (MusicJournal.Stats stats : top) {
                items.add(item(group, stats.last, formatString(R.string.MusigramJournalPlays, formatPluralString("MusigramTimes", stats.plays), LocaleController.formatDuration((int) (stats.listened / 1000)))));
            }
            items.add(MusicListView.Item.space(12));
        }
        int shownDay = 0;
        final Calendar calendar = Calendar.getInstance();
        for (MusicJournal.Entry entry : entries) {
            calendar.setTimeInMillis(entry.started);
            final int day = calendar.get(Calendar.YEAR) * 1000 + calendar.get(Calendar.DAY_OF_YEAR);
            if (day != shownDay) {
                if (shownDay != 0) {
                    items.add(MusicListView.Item.space(12));
                }
                shownDay = day;
                items.add(MusicListView.Item.header(++group, LocaleController.formatDateChat(entry.started / 1000)));
            }
            items.add(item(group, entry, describe(entry)));
        }
        return items;
    }

    private MusicListView.Item item(int group, MusicJournal.Entry entry, CharSequence note) {
        final MessageObject track = music().findPlayed(entry);
        final boolean known = music().findFile(entry) != null;
        final Runnable search = () -> presentFragment(MusicSearchFragment.ofQuery((MusicUi.artist(track) + " " + MusicUi.title(track)).trim()));
        final ArrayList<MessageObject> single = new ArrayList<>();
        single.add(track);
        final MusicListView.Item item = MusicListView.Item.track(group, track,
            known ? () -> playFrom(single, track, "journal" + currentAccount, getString(R.string.MusigramJournal)) : search,
            known ? () -> openTrackMenu(track) : search);
        item.text = note;
        return item;
    }

    /** "23:40, 3:20 of 3:23, playlist" */
    private static String describe(MusicJournal.Entry entry) {
        final String time = LocaleController.getInstance().getFormatterDay().format(new Date(entry.started));
        final String result;
        if (entry.isCurrent()) {
            result = formatString(R.string.MusigramJournalNow, time);
        } else if (entry.end == MusicJournal.END_SKIPPED && !entry.heard) {
            result = formatString(R.string.MusigramJournalSkipped, time, MusicUi.time(entry.position / 1000.));
        } else {
            result = formatString(R.string.MusigramJournalPlayed, time, MusicUi.time(entry.listened / 1000.), MusicUi.time(entry.duration / 1000.));
        }
        return entry.place == null ? result : formatString(R.string.MusigramJournalFrom, result, entry.place);
    }

    /** Whether the wave is better than the mix, counted on this phone. */
    private void showMetrics(MusicJournal.Metrics metrics, MusicMeasure.Stats sound) {
        final Context context = getContext();
        if (context == null) {
            return;
        }
        final StringBuilder text = new StringBuilder();
        int wave = 0;
        for (int mode = 0; mode < metrics.all.length; mode++) {
            final int all = metrics.all[mode];
            if (all == 0) {
                continue;
            }
            final String name = mode == 0 ? getString(R.string.MusigramWaveMetricsMix) : MusicWaveFragment.nameOf(mode);
            text.append(formatString(R.string.MusigramWaveMetricsLine, name, formatPluralString("MusigramTracks", all), Math.round(metrics.heard[mode] * 100f / all), Math.round(metrics.early[mode] * 100f / all)));
            if (mode != 0) {
                wave += all;
                text.append(", ").append(formatString(R.string.MusigramWaveMetricsLikes, Math.round(metrics.liked[mode] * 100f / all)));
            }
            text.append("\n\n");
        }
        text.append(formatString(R.string.MusigramWaveMetricsDays, metrics.days));
        if (wave < ENOUGH || metrics.all[0] < ENOUGH) {
            text.append("\n\n").append(getString(R.string.MusigramWaveMetricsFew));
        }
        text.append("\n\n").append(getString(R.string.MusigramNewMusic));
        addNew(text, getString(R.string.MusigramNewOwn), metrics.newOwn);
        addNew(text, getString(R.string.MusigramNewSimilar), metrics.newSimilar);
        addNew(text, getString(R.string.MusigramNewForwarded), metrics.newForwarded);
        addNew(text, getString(R.string.MusigramNewFresh), metrics.fresh);
        text.append("\n\n").append(getString(R.string.MusigramNewAll));
        addNew(text, formatString(R.string.MusigramFormulaNow, metrics.newFormula.version), metrics.newFormula);
        addNew(text, formatString(R.string.MusigramFormulaBefore, metrics.newPrevious.version), metrics.newPrevious);
        text.append("\n\n").append(getString(R.string.MusigramFormulas));
        addFormula(text, R.string.MusigramFormulaNow, metrics.formula);
        addFormula(text, R.string.MusigramFormulaBefore, metrics.previous);
        text.append("\n\n").append(getString(R.string.MusigramEnergy));
        addJumps(text, R.string.MusigramFormulaNow, metrics.formula);
        addJumps(text, R.string.MusigramFormulaBefore, metrics.previous);
        text.append("\n\n").append(formatString(R.string.MusigramMeasured, sound.measured, sound.withTempo, sound.waiting, sound.failed));
        if (sound.seconds > 0) {
            text.append("\n\n").append(formatString(R.string.MusigramMeasuredTime, String.format(Locale.getDefault(), "%.1f", sound.seconds)));
        }
        if (MusicWave.getLastChoice() > 0) {
            text.append("\n\n").append(formatString(R.string.MusigramChoiceTime, MusicWave.getLastChoice()));
        }
        for (MusicJournal.Comparison past : metrics.past) {
            if (past.formula.all + past.previous.all == 0) {
                continue;
            }
            text.append("\n\n").append(formatString(R.string.MusigramFormulasPast, past.formula.version + 1));
            addFormula(text, R.string.MusigramFormulaNow, past.formula);
            addFormula(text, R.string.MusigramFormulaBefore, past.previous);
            if (past.newFormula.all + past.newPrevious.all > 0) {
                text.append("\n\n").append(getString(R.string.MusigramNewAll));
                addNew(text, formatString(R.string.MusigramFormulaNow, past.newFormula.version), past.newFormula);
                addNew(text, formatString(R.string.MusigramFormulaBefore, past.newPrevious.version), past.newPrevious);
            }
        }
        new AlertDialog.Builder(context)
            .setTitle(getString(R.string.MusigramWaveMetrics))
            .setMessage(text)
            .setPositiveButton(getString(R.string.OK), null)
            .create().show();
    }

    private static void addJumps(StringBuilder text, int title, MusicJournal.Formula formula) {
        text.append("\n\n").append(formatString(title, formula.version)).append(": ");
        if (formula.pairs == 0) {
            text.append(getString(R.string.MusigramFormulaFew));
            return;
        }
        text.append(formatString(R.string.MusigramEnergyLine, formula.pairs, Math.round(formula.jumps * 100f / formula.pairs), (int) Math.round(formula.difference * 100)));
        if (formula.pairs < ENOUGH) {
            text.append(" (").append(getString(R.string.MusigramFormulaFew)).append(")");
        }
    }

    private static void addFormula(StringBuilder text, int title, MusicJournal.Formula formula) {
        addPart(text, formatString(title, formula.version), formula, true);
    }

    private static void addNew(StringBuilder text, String name, MusicJournal.Formula part) {
        addPart(text, name, part, false);
    }

    private static void addPart(StringBuilder text, String name, MusicJournal.Formula formula, boolean likes) {
        text.append("\n\n");
        if (formula.all == 0) {
            text.append(name).append(": ").append(getString(R.string.MusigramFormulaFew));
            return;
        }
        text.append(formatString(R.string.MusigramWaveMetricsLine, name, formatPluralString("MusigramTracks", formula.all), Math.round(formula.heard * 100f / formula.all), Math.round(formula.early * 100f / formula.all)));
        if (likes) {
            text.append(", ").append(formatString(R.string.MusigramWaveMetricsLikes, Math.round(formula.liked * 100f / formula.all)));
        }
        if (formula.all < ENOUGH) {
            text.append(" (").append(getString(R.string.MusigramFormulaFew)).append(")");
        }
    }

    private void askClear() {
        final Context context = getContext();
        if (context == null) {
            return;
        }
        final AlertDialog dialog = new AlertDialog.Builder(context)
            .setTitle(getString(R.string.MusigramJournalClear))
            .setMessage(getString(R.string.MusigramJournalClearText))
            .setPositiveButton(getString(R.string.MusigramJournalClearButton), (d, which) -> MusicJournal.clear(currentAccount, this::reload))
            .setNegativeButton(getString(R.string.Cancel), null)
            .create();
        dialog.show();
        final View button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button instanceof TextView) {
            ((TextView) button).setTextColor(MusicUi.danger());
        }
    }
}
