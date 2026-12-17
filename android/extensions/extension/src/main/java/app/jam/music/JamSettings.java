package app.jam.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import app.jam.music.look.Palette;

/**
 * Jam's page: themes, speed, Discord and Last.fm. It has an icon of its own beside Apple Music's. Built here and not in a
 * layout file, so that it needs nothing of Apple Music's resources.
 */
public final class JamSettings extends Activity {
    private static final int WHITE = 0xFFFFFFFF;
    private static final int DIM = 0xB3FFFFFF;

    private Palette palette;
    private LinearLayout page;
    private TextView discordState;
    private TextView discordButton;
    private TextView lastfmState;
    private TextView lastfmButton;
    private Discord.SignIn discord;
    private Scrobbler.SignIn lastfm;
    private final Runnable watch = this::watch;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Jam.start(this);
        build();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (discord != null) discord.hurry();
        if (lastfm != null) lastfm.hurry();
        watch();
    }

    @Override
    protected void onPause() {
        Jam.main.removeCallbacks(watch);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (discord != null) discord.stop();
        if (lastfm != null) lastfm.stop();
        super.onDestroy();
    }

    // --- The page ---------------------------------------------------------------------------------------------------

    private void build() {
        palette = Look.palette();
        int ground = 0xFF000000 | palette.page;
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(ground);
        window.setNavigationBarColor(ground);
        window.getDecorView().setBackgroundColor(ground);

        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(20), dp(20), dp(40));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(ground);
        scroll.addView(page);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            int bottom = insets.getSystemWindowInsetBottom();  // the keyboard too
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(), insets.getSystemWindowInsetRight(), bottom);
            return insets;
        });
        setContentView(scroll);

        TextView title = text("Jam", 34, WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(title);
        page.addView(text("Discord, Last.fm, speed and themes for Apple Music.", 14, DIM));
        discord();
        lastfm();
        speed();
        themes();
    }

    private void themes() {
        LinearLayout card = card("Theme", Look.canChange() ? "Pages and panels change in Android's dark mode, the accent everywhere."
                : Build.VERSION.SDK_INT < 30 ? "Picking a theme here needs Android 11. This is the one chosen when patching." : "The Jam theme patch was left out.");
        if (!Look.canChange()) return;
        addTheme(card, Look.APPLE, 0xFF000000, 0xFF1C1C1E, 0xFFFA2D48);
        for (String name : Palette.names()) {
            Palette one = Palette.named(name);
            addTheme(card, name, 0xFF000000 | one.page, 0xFF000000 | one.surface, 0xFF000000 | one.accent);
        }
    }

    private void addTheme(LinearLayout card, String name, int ground, int surface, int accent) {
        LinearLayout row = row(card);
        for (int colour : new int[] {ground, surface, accent}) {
            View dot = new View(this);
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(colour);
            shape.setStroke(dp(1), 0x40FFFFFF);
            dot.setBackground(shape);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(20), dp(20));
            size.rightMargin = dp(6);
            row.addView(dot, size);
        }
        boolean on = name.equals(Look.chosen());
        TextView label = text(name, 16, on ? 0xFF000000 | palette.accent : WHITE);
        if (on) label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setPadding(dp(8), 0, 0, 0);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        if (on) row.addView(text("\u2713", 18, 0xFF000000 | palette.accent));
        row.setContentDescription(name + (on ? ", on" : ""));
        row.setOnClickListener(view -> {
            Store.set("theme", name);
            Jam.changed();
            rebuild();
        });
    }

    private void speed() {
        LinearLayout card = card("Speed", "How long Apple Music's animations take. Those of its screens were set when patching.");
        choice(card, "Animations", "motion", true, new String[] {"Quick", "Quicker", "Almost none", "Apple's own"}, new String[] {"40", "25", "5", "100"}, "40");
    }

    private void discord() {
        LinearLayout card = card("Discord", "The song playing, on your profile, with your own Discord application. The Discord app is not needed.");
        field(card, "Discord application ID", "discord.app", InputType.TYPE_CLASS_NUMBER);
        discordState = text("", 14, DIM);
        discordButton = button("Sign in with Discord", view -> {
            if (Discord.signedIn()) {
                Discord.signOut();
                discordState.setTag(null);
                watch();
                return;
            }
            if (Discord.appId().isEmpty()) {
                discordState.setTag("Type your application ID first: the long number at discord.com/developers.");
                watch();
                return;
            }
            if (discord != null) discord.stop();
            discord = new Discord.SignIn((text, over) -> {
                discordState.setTag(over && Discord.signedIn() ? null : text);
                watch();
            });
            discord.start();
        });
        card.addView(discordButton, wide(12));
        card.addView(discordState, wide(10));
        choice(card, "Name in the member list", "discord.line", false, new String[] {"Artist", "Song", "Apple Music"}, new String[] {"state", "details", "name"}, "state");
        toggle(card, "Show the time", "discord.progress", true);
        toggle(card, "Show a Listen on Apple Music button", "discord.button", true);
        toggle(card, "Stay visible while paused", "discord.paused", false);
    }

    private void lastfm() {
        LinearLayout card = card("Last.fm", "Sends what you listen to. Plays made offline are kept and sent later.");
        lastfmState = text("", 14, DIM);
        lastfmButton = button("Connect to Last.fm", view -> {
            if (Scrobbler.signedIn()) {
                Scrobbler.signOut();
                lastfmState.setTag(null);
                watch();
                return;
            }
            if (lastfm != null) lastfm.stop();
            lastfm = new Scrobbler.SignIn((text, over) -> {
                lastfmState.setTag(over && Scrobbler.signedIn() ? null : text);
                watch();
            });
            lastfm.start();
        });
        card.addView(lastfmButton, wide(12));
        card.addView(lastfmState, wide(10));
        toggle(card, "Scrobble", "lastfm.on", true);
        toggle(card, "Show what is playing now", "lastfm.nowPlaying", true);
        field(card, "Your own API key (optional)", "lastfm.key", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field(card, "Its shared secret (optional)", "lastfm.secret", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        card.addView(text("Without a key, plays go through the relay of dagkan's Last.fm Scrobbler.", 12, DIM), wide(8));
    }

    /** What the accounts are up to, each second while the page is seen. */
    private void watch() {
        Jam.main.removeCallbacks(watch);
        boolean in = Discord.signedIn();
        String user = Store.text("discord.user", "");
        say(discordButton, in ? "Sign out of Discord" : "Sign in with Discord");
        String state = Store.text("discord.state", DiscordLink.OFF);
        String said = !in ? "Not signed in."
                : state.equals(DiscordLink.ONLINE) ? "Showing on your profile" + (user.isEmpty() ? "." : " as " + user + ".")
                : state.equals(DiscordLink.APP) ? "Discord does not let this application show a status: turn on the Social SDK for it, then sign in again."
                : state.equals(DiscordLink.NETWORK) ? "Discord cannot be reached, trying again."
                : "Signed in. It shows when music plays.";
        say(discordState, discordState.getTag() != null ? (String) discordState.getTag() : said);

        boolean connected = Scrobbler.signedIn();
        say(lastfmButton, connected ? "Disconnect from Last.fm" : "Connect to Last.fm");
        int waiting = Store.array("lastfm.waiting").length();
        String about = connected ? "Connected as " + Store.object("lastfm.session").optString("name") + ". " + Store.number("lastfm.total", 0) + " sent"
                + (waiting > 0 ? ", " + waiting + " waiting." : ".") : "Not connected.";
        say(lastfmState, lastfmState.getTag() != null ? (String) lastfmState.getTag() : about);
        Jam.main.postDelayed(watch, 1000);
    }

    private static void say(TextView where, String what) {
        if (!what.contentEquals(where.getText())) where.setText(what);
    }

    private void rebuild() {
        int at = ((View) page.getParent()).getScrollY();
        build();
        watch();
        View scroll = (View) page.getParent();
        scroll.post(() -> scroll.scrollTo(0, at));
    }

    // --- Its parts --------------------------------------------------------------------------------------------------

    private LinearLayout card(String name, String about) {
        TextView title = text(name, 20, WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        page.addView(title, wide(28));
        page.addView(text(about, 13, DIM), wide(2));
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(8), dp(16), dp(12));
        card.setBackground(round(0xFF000000 | palette.surface, 16));
        page.addView(card, wide(10));
        return card;
    }

    private LinearLayout row(LinearLayout card) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), null, round(WHITE, 8)));
        card.addView(row, wide(0));
        return row;
    }

    private TextView text(String what, int size, int colour) {
        TextView text = new TextView(this);
        text.setText(what);
        text.setTextSize(size);
        text.setTextColor(colour);
        return text;
    }

    private TextView button(String what, View.OnClickListener action) {
        boolean bright = ((palette.accent >> 16 & 0xFF) * 3 + (palette.accent >> 8 & 0xFF) * 6 + (palette.accent & 0xFF)) / 10 > 150;
        TextView button = text(what, 16, bright ? 0xFF000000 : WHITE);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000), round(0xFF000000 | palette.accent, 12), null));
        button.setOnClickListener(action);
        return button;
    }

    private void toggle(LinearLayout card, String name, String key, boolean usual) {
        LinearLayout row = row(card);
        row.addView(text(name, 16, WHITE), new LinearLayout.LayoutParams(0, -2, 1));
        Switch toggle = new Switch(this);
        toggle.setChecked(Store.flag(key, usual));
        toggle.setContentDescription(name);
        int[][] states = {{android.R.attr.state_checked}, {}};
        toggle.setThumbTintList(new ColorStateList(states, new int[] {0xFF000000 | palette.accent, 0xFFBDBDBD}));
        toggle.setTrackTintList(new ColorStateList(states, new int[] {0x80000000 | palette.accent, 0x60FFFFFF}));
        toggle.setOnCheckedChangeListener((view, on) -> {
            Store.set(key, on);
            Jam.changed();
        });
        row.addView(toggle);
        row.setOnClickListener(view -> toggle.toggle());
    }

    private void choice(LinearLayout card, String name, String key, boolean number, String[] labels, String[] values, String usual) {
        LinearLayout row = row(card);
        row.addView(text(name, 16, WHITE), new LinearLayout.LayoutParams(0, -2, 1));
        TextView now = text("", 16, 0xFF000000 | palette.accent);
        row.addView(now);
        Runnable say = () -> {
            String kept = number ? String.valueOf(Store.number(key, Long.parseLong(usual))) : Store.text(key, usual);
            now.setText(labels[0]);
            for (int i = 0; i < values.length; i++) if (values[i].equals(kept)) now.setText(labels[i]);
        };
        say.run();
        row.setOnClickListener(view -> new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(name).setItems(labels, (dialog, which) -> {
                    Store.set(key, number ? (Object) Long.valueOf(values[which]) : values[which]);
                    Jam.changed();
                    say.run();
                }).show());
    }

    private void field(LinearLayout card, String name, String key, int kind) {
        EditText field = new EditText(this);
        TextView label = text(name, 13, DIM);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);  // the field says it
        card.addView(label, wide(12));
        field.setText(Store.text(key, ""));
        field.setTextColor(WHITE);
        field.setTextSize(16);
        field.setInputType(kind);
        field.setSingleLine();
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        field.setContentDescription(name);
        field.setPadding(dp(12), dp(12), dp(12), dp(12));
        field.setBackground(round(0x1FFFFFFF, 10));
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) { Store.set(key, text.toString().trim()); }
        });
        field.setOnFocusChangeListener((view, focused) -> {
            if (!focused) Jam.changed();
        });
        card.addView(field, wide(4));
    }

    private GradientDrawable round(int colour, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(colour);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private LinearLayout.LayoutParams wide(int above) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(above);
        return size;
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }
}
