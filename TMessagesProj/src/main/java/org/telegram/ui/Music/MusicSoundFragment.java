package org.telegram.ui.Music;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.MusicSound;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/** Musigram: the even loudness and the equalizer. */
public class MusicSoundFragment extends MusicFragment {

    private ImageView backButton;
    private TextView title;
    private EqualizerView equalizer;

    @Override
    protected void createContent(Context context) {
        final LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        backButton = MusicUi.button(context, R.drawable.musigram_back, R.string.MusigramBack, this::finishFragment);
        bar.addView(backButton, LayoutHelper.createLinear(48, 48, 4, 0, 0, 0));
        title = MusicUi.label(context, 20, true);
        title.setText(getString(R.string.MusigramSound));
        bar.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 6, 0, 16, 0));
        header.addView(bar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));

        equalizer = new EqualizerView(context, this::updateList);
    }

    @Override
    protected void updateColors() {
        super.updateColors();
        title.setTextColor(MusicUi.text());
        MusicUi.tint(backButton, MusicUi.text());
        equalizer.invalidate();
    }

    @Override
    protected void onLibraryUpdated() {}

    @Override
    protected ArrayList<MusicListView.Item> buildItems() {
        final ArrayList<MusicListView.Item> items = new ArrayList<>();
        items.add(MusicListView.Item.setting(1, R.drawable.musigram_volume, getString(R.string.MusigramEvenVolume), onOff(MusicSound.isEvenVolumeOn()), () -> {
            MusicSound.setEvenVolumeOn(!MusicSound.isEvenVolumeOn());
            updateList();
        }));
        items.add(MusicListView.Item.note(getString(R.string.MusigramEvenVolumeInfo)));
        items.add(MusicListView.Item.setting(3, R.drawable.musigram_crossfade, getString(R.string.MusigramSkipSilence), onOff(MusicSound.isSkipSilenceOn()), () -> {
            MusicSound.setSkipSilenceOn(!MusicSound.isSkipSilenceOn());
            updateList();
        }));
        items.add(MusicListView.Item.note(getString(R.string.MusigramSkipSilenceInfo)));
        items.add(MusicListView.Item.setting(2, R.drawable.musigram_equalizer, getString(R.string.MusigramEqualizer), onOff(MusicSound.isEqualizerOn()), () -> {
            MusicSound.setEqualizerOn(!MusicSound.isEqualizerOn());
            updateEqualizer();
        }));
        final int preset = MusicSound.getPreset();
        items.add(MusicListView.Item.setting(2, R.drawable.musigram_tune, getString(R.string.MusigramEqPreset), getString(preset < 0 ? R.string.MusigramEqCustom : MusicSound.PRESET_NAMES[preset]), this::showPresets));
        items.add(MusicListView.Item.custom(2, equalizer));
        items.add(MusicListView.Item.note(getString(R.string.MusigramEqInfo)));
        return items;
    }

    private static String onOff(boolean on) {
        return getString(on ? R.string.MusigramOn : R.string.MusigramOff);
    }

    private void updateEqualizer() {
        equalizer.invalidate();
        updateList();
    }

    private void showPresets() {
        final Context context = getContext();
        if (context == null) {
            return;
        }
        final CharSequence[] names = new CharSequence[MusicSound.PRESET_NAMES.length];
        for (int i = 0; i < names.length; i++) {
            names[i] = getString(MusicSound.PRESET_NAMES[i]);
        }
        new AlertDialog.Builder(context)
            .setTitle(getString(R.string.MusigramEqPreset))
            .setItems(names, (dialog, which) -> {
                MusicSound.setPreset(which);
                MusicSound.setEqualizerOn(true);
                updateEqualizer();
            })
            .show();
    }
}
