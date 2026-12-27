package tv.minimal.home;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;

import java.util.regex.Pattern;

/** Минималистичный домашний экран: обои с природой, часы и погода справа сверху, док избранного. */
public class MainActivity extends Activity {

    static final String[] DEFAULT_DOCK = {
            "ar.tvplayer.tv",                  // TiviMate
            "watch.kino",
            "tv.tvip.tvapp.tvipmedia",
            "com.google.android.youtube.tv",
            "ru.astroapps.hdrezka",
            "com.lazycatsoftware.lmd",
    };
    static final String CITY = "Москва";
    static final double LAT = 55.7558, LON = 37.6173;   // Москва

    static final long WALL_REFRESH_MS = 12 * 3600_000L;
    static final int MAX_WALLS = 24;
    /** Отбрасываем снимки Bing с постройками и городами — оставляем природу. */
    static final Pattern NOT_NATURE = Pattern.compile(
            "замок|церк|собор|город|деревн|мост|дворец|храм|башн|монастыр|castle|church|cathedral|city|town|village|bridge|palace|temple|stones|tower|abbey|monument|street"
                    + "|festival|museum|building|lighthouse|harbo|mosque|fort\\b|ruins|skyline|square|market|station"
                    + "|statue|house|hall|library|stadium|chapel|basilica|monastery|carnival|parade",
            Pattern.CASE_INSENSITIVE);

    final Handler ui = new Handler(Looper.getMainLooper());
    final ExecutorService io = worker();
    SharedPreferences prefs;
    float density;

    FrameLayout root;
    ImageView wallA, wallB;
    boolean aOnTop = true;
    ValueAnimator kenBurns;
    TextView weatherView, creditView, focusLabel;
    LinearLayout dock;
    FrameLayout overlay;
    GridView grid;

    final Map<String, AppEntry> apps = new LinkedHashMap<>();
    final List<String> wallFiles = new ArrayList<>();
    int wallIdx = -1;

    static class AppEntry {
        String pkg, label;
        ComponentName component;
        Drawable banner, icon;
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("home", MODE_PRIVATE);
        density = Math.min(getResources().getDisplayMetrics().widthPixels/960f, getResources().getDisplayMetrics().heightPixels/540f);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        restoreOptions();
        floating=new FloatingClock(this);
        buildUi();
        style();
        JSONObject first=options;
        io.execute(()->{
            Map<String,Drawable> decoded=new LinkedHashMap<>();
            try{cleanOldMedia(first);decodeBanners(first,decoded);}catch(Exception ignored){}
            if(!decoded.isEmpty())ui.post(()->{if(!isDestroyed()&&options==first){
                customBanners.putAll(decoded);buildDock();
            }});
        });
        setContentView(root);
        loadApps();
        buildDock();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(packageReceiver, f);
        IntentFilter screen=new IntentFilter(Intent.ACTION_SCREEN_OFF);
        screen.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(wakeEvents,screen);
        checkBoot();
    }

    FloatingClock floating;
    volatile boolean visible;
    volatile int wallEpoch;
    boolean refreshPending, appsDirty;
    final ExecutorService weatherIo = worker();
    TextView forecastView;
    boolean weatherBusy;
    String hours = "";
    final Runnable refreshTick = this::refreshWallsIfStale;

    @Override
    protected void onStart() {
        super.onStart();
        floating.hide();
        ui.removeCallbacks(releaseWalls);
        visible = true;
        if(wakePendingUntil>android.os.SystemClock.elapsedRealtime())scheduleAuto("wake");
        wakePendingUntil=0;
        if (appsDirty) reloadApps();
        loadCachedWalls();
        if (wallA.getDrawable() == null && wallB.getDrawable() == null) showNextWall();
        else if (kenBurns != null && kenBurns.isPaused()) kenBurns.resume();
        ui.postDelayed(wallTick, wallDelay());
        ui.removeCallbacks(weatherTick);
        weatherTick.run();
        refreshWallsIfStale();
    }

    @Override
    protected void onStop() {
        updater.cancel();
        stopStudio();
        visible = false;
        wallEpoch++;
        wallA.animate().cancel();
        wallB.animate().cancel();
        ImageView front = aOnTop ? wallA : wallB;
        ImageView back = aOnTop ? wallB : wallA;
        front.setAlpha(1f);
        back.setAlpha(0f);
        back.setImageDrawable(null);
        ui.removeCallbacks(wallTick);
        ui.removeCallbacks(refreshTick);
        if (kenBurns != null) kenBurns.pause();
        ui.postDelayed(releaseWalls,45000L);
        wakePendingUntil=0;cancelAuto();if(moveDraft!=null){moveDraft=null;appsDirty=true;}
        super.onStop();
        if(!isFinishing()&&!isChangingConfigurations())floating.show(options);
    }

    void reloadApps() {
        moveDraft=null;revision++;appPictures.clear();
        appsDirty = false;
        loadApps();
        buildDock();
        if (grid != null) ((BaseAdapter) grid.getAdapter()).notifyDataSetChanged();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        if(overlay.getVisibility()==View.VISIBLE)focusOverlay();
        else if (dock.getChildCount() > 0 && getCurrentFocus() == null) {
            dock.getChildAt(0).requestFocus();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        wakePendingUntil=0;cancelAuto();if(moveDraft!=null){moveDraft=null;buildDock();}
        // Повторное нажатие «Домой» закрывает список приложений и возвращает фокус в начало дока.
        closeOverlay();
        if (dock.getChildCount() > 0) dock.getChildAt(0).requestFocus();
    }

    @Override
    protected void onDestroy() {
        if (kenBurns != null) kenBurns.cancel();
        floating.hide();
        unregisterReceiver(wakeEvents);
        unregisterReceiver(packageReceiver);
        ui.removeCallbacksAndMessages(null);
        io.shutdownNow();
        weatherIo.shutdownNow();
        downloads.shutdownNow();
        stopStudio();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (overlay.getVisibility() == View.VISIBLE) closeOverlay();
        // На домашнем экране «Назад» ничего не делает.
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU && overlay.getVisibility() != View.VISIBLE) {
            openOverlay();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (visible) reloadApps(); else appsDirty = true;
        }
    };

    void hideSystemBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    // ---------------------------------------------------------------- layout

    int dp(float v) { return Math.round(v * density); }

    TextView text(float sp, int style, int alpha) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(sp));
        t.setTypeface(Typeface.create("sans-serif-light", style));
        t.setTextColor(Color.argb(alpha, 255, 255, 255));
        t.setShadowLayer(dp(6), 0, dp(1), 0x99000000);
        t.setSingleLine(true);
        return t;
    }

    void buildUi() {
        root = new FrameLayout(this);
        FrameLayout.LayoutParams fill = new FrameLayout.LayoutParams(-1, -1);

        GradientDrawable fallback = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0F2027, 0xFF203A43, 0xFF2C5364});
        root.setBackground(fallback);

        wallA = new ImageView(this);
        wallB = new ImageView(this);
        for (ImageView w : new ImageView[]{wallB, wallA}) {
            w.setScaleType(ImageView.ScaleType.CENTER_CROP);
            w.setAlpha(0f);
            root.addView(w, fill);
        }

        View left = shadeLeft = new View(this);
        left.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xCF061010,0x35061010,0x00061010}));
        root.addView(left, new FrameLayout.LayoutParams(dp(610), -1));
        View bottom = shadeBottom = new View(this);
        bottom.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xE0060C0E,0x72060C0E,0x00060C0E}));
        root.addView(bottom, new FrameLayout.LayoutParams(-1, dp(260), Gravity.BOTTOM));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        TextClock clock = mainClock = new TextClock(this);
        clock.setFormat24Hour("HH:mm");
        clock.setFormat12Hour("HH:mm");
        clock.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 86);
        clock.setTypeface(Typeface.create("sans-serif-thin", Typeface.NORMAL));
        clock.setTextColor(Color.WHITE);
        clock.setIncludeFontPadding(false);
        clock.setLetterSpacing(-0.04f);
        info.addView(clock);
        TextClock date = new TextClock(this);
        date.setFormat24Hour("EEEE, d MMMM");
        date.setFormat12Hour("EEEE, d MMMM");
        date.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        date.setTextColor(Color.WHITE);
        info.addView(date);
        weatherView = text(17, Typeface.NORMAL, 255);
        weatherView.setPadding(0, dp(10), 0, dp(10));
        weatherView.setText(CITY);
        info.addView(weatherView);
        forecastView = text(15, Typeface.NORMAL, 235);
        forecastView.setSingleLine(false);
        forecastView.setTypeface(Typeface.MONOSPACE);
        forecastView.setLineSpacing(dp(4),1);
        info.addView(forecastView);
        FrameLayout.LayoutParams pos = new FrameLayout.LayoutParams(dp(510), -2, Gravity.LEFT | Gravity.TOP);
        pos.setMargins(dp(56),dp(48),0,0);
        root.addView(info,pos);

        creditView = text(11, Typeface.NORMAL, 220);
        creditView.setMaxWidth(dp(390));
        creditView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        creditView.setPadding(dp(10),dp(5),dp(10),dp(5));
        GradientDrawable shade = new GradientDrawable();
        shade.setColor(0x78121C20);
        shade.setCornerRadius(dp(18));
        creditView.setBackground(shade);
        creditView.setVisibility(View.GONE);
        FrameLayout.LayoutParams creditLp = new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.RIGHT);
        creditLp.setMargins(0,dp(38),dp(48),0);
        root.addView(creditView,creditLp);

        focusLabel = text(36, Typeface.BOLD, 255);
        focusLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        focusLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams labelLp = new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
        labelLp.setMargins(dp(56),0,dp(56),dp(133));
        root.addView(focusLabel,labelLp);

        HorizontalScrollView scroller = dockScroller = new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setClipToPadding(false);
        dock = new LinearLayout(this);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setClipChildren(false);
        dock.setClipToPadding(false);
        dock.setPadding(dp(8),dp(14),dp(8),dp(14));
        scroller.addView(dock);
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
        dockLp.setMargins(dp(40),0,dp(36),dp(37));
        root.addView(scroller,dockLp);
        buildOverlay();
    }

    void roundClip(View v, final float radius) {
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        v.setClipToOutline(true);
    }

    /** Плитка приложения 16:9: баннер, а если его нет — иконка на тёмной подложке. */
    View appTile(AppEntry e, int w, int h) {
        FrameLayout tile = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF2B2D31);
        bg.setCornerRadius(dp(12));
        tile.setBackground(bg);
        ImageView img = new ImageView(this);
        Drawable banner=customBanners.containsKey(e.pkg)?customBanners.get(e.pkg):e.banner;
        if (banner != null) {
            img.setImageDrawable(banner);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.addView(img, new FrameLayout.LayoutParams(-1, -1));
        } else {
            img.setImageDrawable(e.icon);
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int s = (int) (h * 0.62f);
            tile.addView(img, new FrameLayout.LayoutParams(s, s, Gravity.CENTER));
        }
        roundClip(tile, dp(12));
        tile.setLayoutParams(new ViewGroup.LayoutParams(w, h));
        return tile;
    }

    void focusEffect(View v, boolean focused) {
        if (v instanceof FrameLayout) {
            GradientDrawable border = new GradientDrawable();
            border.setCornerRadius(dp(12));
            border.setStroke(dp(2.5f),Color.parseColor(options.optString("accent","#a1f4d0")));
            v.setForeground(focused ? border : null);
        }
        v.animate().scaleX(focused ? 1.075f : 1f).scaleY(focused ? 1.075f : 1f)
                .translationZ(focused ? dp(14) : 0).setDuration(options.optBoolean("animateFocus",true)?160:0)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    // ---------------------------------------------------------------- apps & dock

    void loadApps() {
        PackageManager pm = getPackageManager();
        apps.clear();
        List<ResolveInfo> all = new ArrayList<>();
        all.addAll(pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0));
        all.addAll(pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0));
        for (ResolveInfo ri : all) {
            ActivityInfo ai = ri.activityInfo;
            if (ai.packageName.equals(getPackageName()) || apps.containsKey(ai.packageName)) continue;
            AppEntry e = new AppEntry();
            e.pkg = ai.packageName;
            e.component = new ComponentName(ai.packageName, ai.name);
            e.label = String.valueOf(ri.loadLabel(pm));
            e.banner = ai.loadBanner(pm);
            if (e.banner == null) e.banner = ai.applicationInfo.loadBanner(pm);
            if(e.banner==null)e.icon = ri.loadIcon(pm);
            apps.put(e.pkg, e);
        }
        List<AppEntry> sorted = new ArrayList<>(apps.values());
        final Collator c = Collator.getInstance(new Locale("ru"));
        Collections.sort(sorted, (a, b) -> c.compare(a.label, b.label));
        apps.clear();
        for (AppEntry e : sorted) apps.put(e.pkg, e);
    }

    List<String> dockPackages() {
        String saved = prefs.getString("dock", null);
        List<String> list = saved == null ? Arrays.asList(DEFAULT_DOCK) : Arrays.asList(saved.split(","));
        List<String> out = new ArrayList<>();
        for (String p : list) if (!p.isEmpty() && apps.containsKey(p)) out.add(p);
        return out;
    }

    void saveDock(List<String> pkgs) {
        revision++;
        prefs.edit().putString("dock", android.text.TextUtils.join(",", pkgs)).apply();
    }

    void buildDock() {
        View focused = getCurrentFocus();
        int focusIndex = focused != null && focused.getParent() == dock ? dock.indexOfChild(focused) : 0;
        dock.removeAllViews();
        final List<String> pkgs = moveDraft==null?dockPackages():moveDraft;
        for (int i = 0; i < pkgs.size(); i++) {
            final AppEntry e = apps.get(pkgs.get(i));
            final int index = i;
            View tile = appTile(e, dp(tileWidth()), dp(tileWidth()*9f/16));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(tileWidth()), dp(tileWidth()*9f/16));
            lp.setMargins(dp(8), 0, dp(8), 0);
            tile.setFocusable(true);
            tile.setOnFocusChangeListener((v, has) -> {
                focusEffect(v, has);
                if (has) focusLabel.setText(appName(e));
            });
            tile.setOnClickListener(v -> launch(e));
            tile.setOnLongClickListener(v -> {tileMenu(e,index);return true;});
            dock.addView(tile, lp);
        }
        dock.addView(glyphButton(GlyphView.GRID, "Все приложения", v -> openOverlay()));
        dock.addView(glyphButton(GlyphView.GEAR, "Настройки", v -> {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) {
            }
        }));
        dock.getChildAt(dock.getChildCount()-1).setOnLongClickListener(v->{studioDialog();return true;});
        View target = dock.getChildAt(Math.min(focusIndex, dock.getChildCount() - 1));
        if (target != null && overlay.getVisibility() != View.VISIBLE) target.requestFocus();
        if (focusIndex < pkgs.size()) focusLabel.setText(appName(apps.get(pkgs.get(focusIndex))));
        else focusLabel.setText(focusIndex==pkgs.size()?"Все приложения":"Настройки");
    }

    View glyphButton(int kind, final String label, View.OnClickListener click) {
        GlyphView g = new GlyphView(this, kind);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x40FFFFFF);
        g.setBackground(bg);
        g.setFocusable(true);
        g.setOnFocusChangeListener((v, has) -> {
            focusEffect(v, has);
            ((GradientDrawable) v.getBackground()).setColor(has ? 0xCCFFFFFF : 0x40FFFFFF);
            ((GlyphView) v).setDark(has);
            if (has) focusLabel.setText(label);
        });
        g.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(46), dp(46));
        lp.setMargins(dp(10), 0, dp(4), 0);
        g.setLayoutParams(lp);
        return g;
    }

    void launch(AppEntry e) {
        PackageManager pm = getPackageManager();
        Intent i = pm.getLeanbackLaunchIntentForPackage(e.pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(e.pkg);
        if (i == null) i = new Intent(Intent.ACTION_MAIN).setComponent(e.component);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            prefs.edit().putString("recent",Rules.history(prefs.getString("recent",""),e.pkg)).apply();
        } catch (Exception ex) {
            focusLabel.setText("Не удалось открыть " + e.label);
        }
    }

    // ---------------------------------------------------------------- all apps overlay

    List<AppEntry> visibleApps(){
        List<AppEntry> list=new ArrayList<>(apps.values());
        JSONArray hidden=options.optJSONArray("hidden");
        if(hidden!=null){
            Set<String> ids=new HashSet<>();
            for(int i=0;i<hidden.length();i++)ids.add(hidden.optString(i));
            list.removeIf(e->ids.contains(e.pkg));
        }
        return list;
    }
    void buildOverlay() {
        overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xE0101114);
        overlay.setVisibility(View.GONE);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(60), dp(36), dp(60), 0);
        TextView title = text(26, Typeface.NORMAL, 0xFF);
        title.setText("Все приложения");
        col.addView(title);
        TextView hint = text(12, Typeface.NORMAL, 0x99);
        hint.setText("Удерживайте OK, чтобы добавить приложение в док или убрать его");
        hint.setPadding(0, dp(4), 0, dp(18));
        col.addView(hint);

        grid = new GridView(this);
        grid.setNumColumns(6);
        grid.setFocusable(true);
        grid.setVerticalSpacing(dp(22));
        grid.setHorizontalSpacing(dp(18));
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setClipToPadding(false);
        grid.setClipChildren(false);
        grid.setPadding(dp(8), dp(10), dp(8), dp(40));
        grid.setVerticalScrollBarEnabled(false);
        grid.setAdapter(new BaseAdapter() {
            List<AppEntry> entries = visibleApps();
            Set<String> favorites = new HashSet<>(dockPackages());
            @Override public void notifyDataSetChanged(){
                entries = visibleApps();
                favorites = new HashSet<>(dockPackages());
                super.notifyDataSetChanged();
            }
            @Override public int getCount() { return entries.size(); }
            @Override public Object getItem(int p) { return entries.get(p); }
            @Override public long getItemId(int p) { return p; }
            @Override
            public View getView(int p, View convert, ViewGroup parent) {
                AppEntry e = entries.get(p);
                LinearLayout cell = new LinearLayout(MainActivity.this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setClipChildren(false);
                View tile = appTile(e, dp(124), dp(70));
                cell.addView(tile, new LinearLayout.LayoutParams(dp(124), dp(70)));
                TextView name = text(12, Typeface.NORMAL, 0xCC);
                name.setText((favorites.contains(e.pkg) ? "★ " : "") + appName(e));
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                name.setGravity(Gravity.CENTER);
                name.setPadding(0, dp(8), 0, 0);
                cell.addView(name, new LinearLayout.LayoutParams(dp(124), -2));
                return cell;
            }
        });
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            View last;
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (last != null) focusEffect(((ViewGroup) last).getChildAt(0), false);
                if (view != null) focusEffect(((ViewGroup) view).getChildAt(0), true);
                last = view;
            }
            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                if (last != null) focusEffect(((ViewGroup) last).getChildAt(0), false);
                last = null;
            }
        });
        grid.setOnItemClickListener((parent, view, position, id) -> {
            AppEntry e = (AppEntry) grid.getAdapter().getItem(position);
            closeOverlay();
            launch(e);
        });
        grid.setOnItemLongClickListener((parent, view, position, id) -> {
            AppEntry e = (AppEntry) grid.getAdapter().getItem(position);
            List<String> d = new ArrayList<>(dockPackages());
            if (d.contains(e.pkg)) d.remove(e.pkg); else if(d.size()<40)d.add(e.pkg); else return true;
            saveDock(d);
            buildDock();
            ((BaseAdapter) grid.getAdapter()).notifyDataSetChanged();
            grid.setSelection(position);
            return true;
        });
        col.addView(grid, new LinearLayout.LayoutParams(-1, -1));
        overlay.addView(col, new FrameLayout.LayoutParams(-1, -1));
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
    }

    HorizontalScrollView dockScroller;
    int returnIndex, lastCell;
    void focusOverlay(){
        if(overlay.getVisibility()!=View.VISIBLE)return;
        if(grid.getCount()>0){
            grid.requestFocus();
            grid.setSelection(Math.min(lastCell,grid.getCount()-1));
        }else{
            overlay.setFocusable(true);
            overlay.requestFocus();
        }
    }
    void openOverlay() {
        if(overlay.getVisibility()==View.VISIBLE)return;
        returnIndex=Math.max(0,dock.indexOfChild(getCurrentFocus()));
        dockScroller.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        dockScroller.setVisibility(View.INVISIBLE);
        focusLabel.setVisibility(View.INVISIBLE);
        ((BaseAdapter)grid.getAdapter()).notifyDataSetChanged();
        overlay.setAlpha(0f);
        overlay.setVisibility(View.VISIBLE);
        overlay.animate().alpha(1f).setDuration(180).start();
        focusOverlay();
    }
    void closeOverlay() {
        if (overlay.getVisibility()!=View.VISIBLE)return;
        lastCell=Math.max(0,grid.getSelectedItemPosition());
        overlay.animate().cancel();
        overlay.setVisibility(View.GONE);
        dockScroller.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        dockScroller.setVisibility(View.VISIBLE);
        focusLabel.setVisibility(options.optBoolean("caption",true)?View.VISIBLE:View.INVISIBLE);
        View target=dock.getChildAt(Math.min(returnIndex,dock.getChildCount()-1));
        if(target!=null)target.requestFocus();
    }

    // ---------------------------------------------------------------- wallpapers

    File wallDir() {
        File d = new File(getFilesDir(), "walls");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    void loadCachedWalls() {
        wallFiles.clear();
        File[] files = wallDir().listFiles();
        if (files == null) return;
        for (File f : files) if (f.getName().endsWith(".jpg")) wallFiles.add(f.getName());
        Collections.shuffle(wallFiles);
    }

    final Runnable wallTick = new Runnable() {
        @Override
        public void run() {
            if(options.optString("photo").isEmpty())showNextWall();
            ui.postDelayed(this, wallDelay());
        }
    };

    void showNextWall() {
        if (!visible) return;
        final int version=wallEpoch;
        int lastAlbum=albumIndex;
        final String custom=options.optString("photo").isEmpty()?albumPhoto():options.optString("photo");
        if(lastAlbum>=0&&custom.isEmpty())refreshWallsIfStale();
        if(!custom.isEmpty()){
            io.execute(()->{
                if(!visible||version!=wallEpoch)return;
                BitmapFactory.Options opts=new BitmapFactory.Options();
                opts.inPreferredConfig=Bitmap.Config.RGB_565;
                Bitmap b=BitmapFactory.decodeFile(new File(getFilesDir(),custom).getPath(),opts);
                if(b!=null)ui.post(()->{if(visible&&version==wallEpoch)crossfade(b,"");});
            });
            return;
        }
        if(wallFiles.isEmpty())return;
        wallIdx = (wallIdx + 1) % wallFiles.size();
        if(wallFiles.size()>1&&wallFiles.get(wallIdx).equals(previousWall))wallIdx=(wallIdx+1)%wallFiles.size();
        final String name = wallFiles.get(wallIdx);
        previousWall=name;
        final int w = getResources().getDisplayMetrics().widthPixels;
        io.execute(() -> {
            if (!visible) return;
            File f = new File(wallDir(), name);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            o.inSampleSize = 1;
            while (o.outWidth / (o.inSampleSize * 2) >= w) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            o.inPreferredConfig=Bitmap.Config.RGB_565;
            if (!visible) return;
            final Bitmap bmp = BitmapFactory.decodeFile(f.getPath(), o);
            if (bmp == null) {
                f.delete();
                return;
            }
            final String credit = prefs.getString("credit_" + name, "");
            ui.post(() -> { if (visible && version==wallEpoch) crossfade(bmp, credit); });
        });
    }

    void crossfade(Bitmap bmp, String credit) {
        final ImageView in = aOnTop ? wallB : wallA;
        final ImageView out = aOnTop ? wallA : wallB;
        aOnTop = !aOnTop;
        in.animate().cancel();out.animate().cancel();
        in.setImageBitmap(bmp);contrast(bmp);
        // Новый слой — поверх старых обоев, но под текстом и доком (индексы 0 и 1 — обои).
        root.removeView(in);
        root.addView(in, 1, new FrameLayout.LayoutParams(-1, -1));
        in.setAlpha(0f);
        in.animate().alpha(1f).setDuration(out.getDrawable()==null ? 0L : 850L).setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator()).withEndAction(() -> {
            out.setAlpha(0f);
            out.setImageDrawable(null);
        }).start();
        creditView.setText(credit);
        creditView.setVisibility(credit.isEmpty()||!options.optBoolean("credits") ? View.GONE : View.VISIBLE);
        glass();
        animateWall(in);
    }
    void animateWall(ImageView in){

        // Медленный «эффект Кена Бёрнса», как в заставках Apple TV.
        if (kenBurns != null) kenBurns.cancel();
        in.setTranslationX(0);
        in.setScaleX(1f);
        in.setScaleY(1f);
        if (!options.optBoolean("motion")) {kenBurns=null;return;}
        kenBurns = ValueAnimator.ofFloat(1f, 1.07f);
        kenBurns.setDuration(wallDelay() + 2000);
        kenBurns.setInterpolator(new LinearInterpolator());
        kenBurns.addUpdateListener(a -> {
            float s = (float) a.getAnimatedValue();
            if(options.optBoolean("horizontal")){
                in.setScaleX(1.08f);in.setScaleY(1.08f);
                in.setTranslationX((a.getAnimatedFraction()-.5f)*in.getWidth()*.075f);
            }else{in.setScaleX(s);in.setScaleY(s);}
        });
        kenBurns.start();
    }

    void refreshWallsIfStale() {
        if (!visible || refreshPending || !options.optString("photo").isEmpty()) return;
        ui.removeCallbacks(refreshTick);
        if(options.optBoolean("useAlbum")&&albumIndex>=0)return;
        long age = System.currentTimeMillis() - prefs.getLong("walls_fetched", 0);
        if (age >= 0 && age < WALL_REFRESH_MS && !wallFiles.isEmpty()) {
            ui.postDelayed(refreshTick, WALL_REFRESH_MS - age);
            return;
        }
        refreshPending = true;
        final int epoch = wallEpoch;
        downloads.execute(() -> {
            boolean complete = true;
            Set<String> seen = new HashSet<>();
            for (int idx : new int[]{0, 7}) {
                if (!visible || epoch != wallEpoch) { complete = false; break; }
                try {
                    JSONObject j = new JSONObject(new String(download(
                            "https://www.bing.com/HPImageArchive.aspx?format=js&n=8&mkt=ru-RU&idx=" + idx, epoch), "UTF-8"));
                    JSONArray imgs = j.getJSONArray("images");
                    for (int i = 0; i < imgs.length(); i++) {
                        if (!visible || epoch != wallEpoch) { complete = false; break; }
                        JSONObject im = imgs.getJSONObject(i);
                        String base = im.getString("urlbase");
                        String credit = im.optString("copyright", "");
                        if (!seen.add(base) || NOT_NATURE.matcher(credit).find()) continue;
                        String name = base.replaceAll("[^A-Za-z0-9_]", "_") + ".jpg";
                        File f = new File(wallDir(), name);
                        if (!f.exists()) {
                            byte[] data = download("https://www.bing.com" + base + "_1920x1080.jpg",epoch);
                            if (!visible || epoch != wallEpoch) { complete = false; break; }
                            BitmapFactory.Options bounds = new BitmapFactory.Options();
                            bounds.inJustDecodeBounds = true;
                            BitmapFactory.decodeByteArray(data,0,data.length,bounds);
                            if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > 4096 ||
                                    bounds.outHeight > 2160) { complete = false; continue; }
                            File tmp = new File(wallDir(), name + ".part");
                            try (FileOutputStream fo = new FileOutputStream(tmp)) {
                                fo.write(data);
                            }
                            if (!tmp.renameTo(f)) { tmp.delete(); complete = false; continue; }
                        }
                        prefs.edit().putString("credit_" + name, credit).apply();
                    }
                } catch (Exception ignored) {
                    complete = false;
                }
            }
            trimWalls();
            final boolean success = complete;
            ui.post(() -> {
                refreshPending = false;
                if (epoch != wallEpoch) { if (visible) refreshWallsIfStale(); return; }
                if (success) prefs.edit().putLong("walls_fetched", System.currentTimeMillis()).apply();
                if (!visible) return;
                loadCachedWalls();
                if (wallA.getDrawable() == null && wallB.getDrawable() == null) showNextWall();
                ui.postDelayed(refreshTick, success && !wallFiles.isEmpty() ? WALL_REFRESH_MS : 15 * 60_000L);
            });
        });
    }

    void trimWalls() {
        File[] files = wallDir().listFiles((d, n) -> n.endsWith(".jpg"));
        if (files == null || files.length <= MAX_WALLS) return;
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (int i = 0; i < files.length - MAX_WALLS; i++) files[i].delete();
    }

    // ---------------------------------------------------------------- weather

    void renderWeather() {
        long updated = prefs.getLong("weatherTime",0);
        boolean old = updated <= 0 || System.currentTimeMillis()-updated > 3600000L;
        String line = prefs.getString("weather",options.optString("city",CITY)).replace("\n","  ");
        int sep=line.indexOf("  ");
        if(sep>0&&sep<8&&line.contains("°")){
            WeatherIcon icon=new WeatherIcon(line.substring(0,sep));
            icon.setBounds(0,0,dp(26),dp(26));
            weatherView.setCompoundDrawables(icon,null,null,null);
            weatherView.setCompoundDrawablePadding(dp(7));
            line=line.substring(sep+2).trim();
        }else weatherView.setCompoundDrawables(null,null,null,null);
        weatherView.setText(line + (old && updated > 0 ? "  ·  данные устарели" : ""));
        forecastView.setText(old ? "" : Forecast.format(prefs.getString("hours",""),System.currentTimeMillis()));
    }

    final Runnable weatherTick = new Runnable() {
        @Override public void run() {
            if (isDestroyed() || weatherBusy) return;
            renderWeather();
            long wait = Forecast.delay(prefs.getLong("weatherTime",0),System.currentTimeMillis(),weatherDelay());
            if (wait > 0) { ui.postDelayed(this,wait); return; }
            weatherBusy = true;
            final JSONObject current=options;
            weatherIo.execute(() -> {
                hours = "";
                String line = fetchWeather(current);
                String hourly=hours;
                ui.post(() -> {
                    if (isDestroyed()) return;
                    weatherBusy = false;
                    if(current!=options){weatherTick.run();return;}
                    if(line!=null)prefs.edit().putString("weather",line).putString("hours",hourly)
                        .putLong("weatherTime",System.currentTimeMillis()).apply();
                    renderWeather();
                    ui.postDelayed(this,line == null ? 5 * 60000L : weatherDelay());
                });
            });
        }
    };

    void forecast(JSONArray series) {
        StringBuilder result = new StringBuilder();
        try {
            for (int i=0; i<Math.min(series.length(),8); i++) {
                JSONObject row = series.getJSONObject(i);
                long when = java.time.Instant.parse(row.getString("time")).toEpochMilli();
                long temp = Math.round(row.getJSONObject("data").getJSONObject("instant")
                        .getJSONObject("details").getDouble("air_temperature"));
                result.append(when).append(':').append(temp).append(',');
            }
        } catch (Exception ignored) {}
        hours = result.toString();
    }

    String fetchWeather(JSONObject current) {
        double lat=current.optDouble("lat",LAT),lon=current.optDouble("lon",LON);
        String source=current.optString("source","auto");
        if(!source.equals("open"))
        try { // met.no — доступен без ключа и отвечает из России
            JSONArray series = new JSONObject(httpGet(String.format(Locale.US,
                    "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.4f&lon=%.4f", lat, lon)))
                    .getJSONObject("properties").getJSONArray("timeseries");
            JSONObject now = series.getJSONObject(0).getJSONObject("data");
            double t = now.getJSONObject("instant").getJSONObject("details").getDouble("air_temperature");
            String sym = now.getJSONObject("next_1_hours").getJSONObject("summary").getString("symbol_code");
            forecast(series);
            return formatWeather(t, metno(sym));
        } catch (Exception ignored) {
        }
        if(!source.equals("met"))try {
            JSONObject result = new JSONObject(httpGet(String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                    + "&current=temperature_2m,weather_code,is_day&hourly=temperature_2m&forecast_days=2&timeformat=unixtime&timezone=Europe%%2FMoscow",lat,lon)));
            JSONObject c=result.getJSONObject("current");
            JSONObject h=result.optJSONObject("hourly");
            if(h!=null){
                JSONArray times=h.getJSONArray("time"),temps=h.getJSONArray("temperature_2m");
                StringBuilder buf=new StringBuilder();
                for(int i=0;i<times.length();i++)buf.append(times.getLong(i)*1000L).append(':').append(Math.round(temps.getDouble(i))).append(',');
                hours=buf.toString();
            }
            return formatWeather(c.getDouble("temperature_2m"), wmo(c.getInt("weather_code"), c.optInt("is_day", 1) == 1));
        }catch(Exception ignored){}
        if(!source.equals("auto")||lat!=LAT||lon!=LON)return null;
        try { // запасной источник
            JSONObject c = new JSONObject(httpGet("https://wttr.in/Moscow,Russia?format=j1"))
                    .getJSONArray("current_condition").getJSONObject(0);
            return formatWeather(c.getDouble("temp_C"), wwo(c.getInt("weatherCode")));
        } catch (Exception ignored) {
        }
        return null;
    }

    String formatWeather(double t, String[] cond) {
        long r = Math.round(t);
        String temp = (r > 0 ? "+" : "") + r + "°";
        return cond[0] + "  " + temp + "   " + options.optString("city",CITY) + (cond[1].isEmpty() ? "" : " · " + cond[1]);
    }

    /** Символы met.no (clearsky_day, lightrain, …) → {значок, описание}. */
    static String[] metno(String s) {
        boolean night = s.endsWith("_night") || s.endsWith("_polartwilight");
        if (s.contains("thunder")) return new String[]{"⛈", "Гроза"};
        if (s.contains("sleet")) return new String[]{"🌨", "Мокрый снег"};
        if (s.contains("snow")) return new String[]{"🌨", "Снег"};
        if (s.contains("rainshowers")) return new String[]{"🌦", "Ливень"};
        if (s.contains("rain")) return new String[]{"🌧", s.startsWith("light") ? "Небольшой дождь" : "Дождь"};
        if (s.startsWith("fog")) return new String[]{"🌫", "Туман"};
        if (s.startsWith("clearsky")) return new String[]{night ? "🌙" : "☀️", "Ясно"};
        if (s.startsWith("fair")) return new String[]{night ? "🌙" : "🌤", "Малооблачно"};
        if (s.startsWith("partlycloudy")) return new String[]{"⛅", "Переменная облачность"};
        if (s.startsWith("cloudy")) return new String[]{"☁️", "Пасмурно"};
        return new String[]{"🌡", ""};
    }

    /** Коды WMO (Open-Meteo) → {значок, описание}. */
    static String[] wmo(int code, boolean day) {
        if (code == 0) return new String[]{day ? "☀️" : "🌙", "Ясно"};
        if (code == 1) return new String[]{day ? "🌤" : "🌙", "Малооблачно"};
        if (code == 2) return new String[]{"⛅", "Переменная облачность"};
        if (code == 3) return new String[]{"☁️", "Пасмурно"};
        if (code == 45 || code == 48) return new String[]{"🌫", "Туман"};
        if (code >= 51 && code <= 57) return new String[]{"🌦", "Морось"};
        if (code >= 61 && code <= 67) return new String[]{"🌧", "Дождь"};
        if (code >= 71 && code <= 77) return new String[]{"🌨", "Снег"};
        if (code >= 80 && code <= 82) return new String[]{"🌧", "Ливень"};
        if (code == 85 || code == 86) return new String[]{"🌨", "Снегопад"};
        if (code >= 95) return new String[]{"⛈", "Гроза"};
        return new String[]{"🌡", ""};
    }

    /** Коды WWO (wttr.in) → {значок, описание}. */
    static String[] wwo(int c) {
        if (c == 113) return new String[]{"☀️", "Ясно"};
        if (c == 116) return new String[]{"⛅", "Переменная облачность"};
        if (c == 119 || c == 122) return new String[]{"☁️", "Пасмурно"};
        if (c == 143 || c == 248 || c == 260) return new String[]{"🌫", "Туман"};
        if (c == 200 || (c >= 386 && c <= 395)) return new String[]{"⛈", "Гроза"};
        if (c == 179 || c == 227 || c == 230 || (c >= 320 && c <= 338) || (c >= 362 && c <= 377))
            return new String[]{"🌨", "Снег"};
        return new String[]{"🌧", "Дождь"};
    }

    // ---------------------------------------------------------------- http

    byte[] download(String url, int epoch) throws Exception {
        if (epoch >= 0 && (!visible || wallEpoch != epoch)) throw new java.io.InterruptedIOException();
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(20_000);
        // met.no отклоняет запросы без осмысленного User-Agent.
        c.setRequestProperty("User-Agent", "MinimalHome/2.0 (Android TV launcher)");
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (epoch >= 0 && (!visible || wallEpoch != epoch)) throw new java.io.InterruptedIOException();
                if (out.size() + n > 8 * 1024 * 1024) throw new java.io.IOException("Response too large");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    String httpGet(String url) throws Exception {
        return new String(download(url,-1), "UTF-8");
    }

    static ExecutorService worker(){
        java.util.concurrent.ThreadPoolExecutor pool=new java.util.concurrent.ThreadPoolExecutor(
                0,1,20,java.util.concurrent.TimeUnit.SECONDS,new java.util.concurrent.LinkedBlockingQueue<>());
        return pool;
    }

    final Runnable releaseWalls=()->{
        if(visible)return;
        if(kenBurns!=null){kenBurns.cancel();kenBurns.removeAllUpdateListeners();kenBurns=null;}
        wallA.setImageDrawable(null);
        wallB.setImageDrawable(null);
        glassSample=null;
        dock.setBackground(null);
    };
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if(!visible && level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) releaseWalls.run();
    }

    volatile JSONObject options;
    volatile StudioServer studio;
    android.app.AlertDialog pairing;
    final Runnable expiry = this::stopStudio;
    int revision;
    TextClock mainClock;
    View shadeLeft, shadeBottom;
    Bitmap glassSample;
    final Map<String,Drawable> customBanners = new LinkedHashMap<>();
    final Map<String,String> appPictures = new LinkedHashMap<>();
    final ExecutorService downloads = worker();

    void restoreOptions(){
        try{
            options=StudioOptions.defaults();
            String stored=prefs.getString("studio",null);
            if(stored!=null) options=new JSONObject(stored);
            String photo=options.optString("photo");
            if(!photo.isEmpty()&&!media(photo).isFile())options.put("photo","");
        }catch(Exception ignored){}
    }

    void stopStudio(){
        ui.removeCallbacks(expiry);
        StudioServer old=studio;
        studio=null;
        if(old!=null)old.close();
        if(pairing!=null){pairing.dismiss();pairing=null;}
        appPictures.clear();
    }

    void studioDialog(){
        if(studio!=null&&studio.active()){
            new android.app.AlertDialog.Builder(this).setTitle("Веб-доступ активен")
                .setMessage("http://"+studio.host+"\nКод "+studio.displayPin())
                .setNegativeButton("Оставить",null)
                .setPositiveButton("Отключить",(d,b)->stopStudio()).show();
            return;
        }
        stopStudio();
        try{
            java.net.InetAddress addr=null;
            for(java.net.NetworkInterface net:Collections.list(java.net.NetworkInterface.getNetworkInterfaces())){
                if(!net.isUp()||net.isLoopback())continue;
                for(java.net.InetAddress ip:Collections.list(net.getInetAddresses()))
                    if(ip instanceof java.net.Inet4Address && ip.isSiteLocalAddress() &&
                       (addr==null||net.getName().startsWith("wlan")||net.getName().startsWith("eth")))addr=ip;
                if(addr!=null&&net.getName().startsWith("eth"))break;
            }
            if(addr==null)throw new java.io.IOException();
            ByteArrayOutputStream page=new ByteArrayOutputStream();
            try(InputStream input=getAssets().open("index.html")){
                byte[] buf=new byte[8192];int count;
                while((count=input.read(buf))!=-1)page.write(buf,0,count);
            }
            final StudioServer[] session=new StudioServer[1];
            studio=session[0]=new StudioServer(addr,8787,page.toByteArray(),(route,body)->{
                JSONObject input=new JSONObject(body);
                JSONObject clean=null;
                Map<String,Drawable> banners=new LinkedHashMap<>();
                if(route.equals("/apply")){
                    Set<String> installed=onUi(()->new HashSet<>(apps.keySet()));
                    clean=StudioOptions.clean(input.getJSONObject("config"),installed,MainActivity::checkImage);
                    storeMedia(clean);
                    decodeBanners(clean,banners);
                }
                final JSONObject cfg=clean;
                JSONObject snapshot=onUi(()->{
                    if(studio!=session[0]||!studio.active()||!visible||isDestroyed())throw new IllegalStateException();
                    if(cfg!=null){
                        if(input.getInt("revision")!=revision)throw new java.util.ConcurrentModificationException();
                        applyStudio(cfg,banners);
                    }
                    if(pairing!=null){pairing.dismiss();pairing=null;}
                    return snapshot();
                });
                expandMedia(snapshot.getJSONObject("config"));
                return snapshot.toString();
            });
            studio.start();
            ui.postDelayed(expiry,900000L);
            pairing=new android.app.AlertDialog.Builder(this).setTitle("Minimal Home · Веб-доступ")
                .setMessage("Откройте в домашней сети\nhttp://"+studio.host+"\n\nКод  "+studio.displayPin()+
                    "\n\nСеанс закроется через 15 минут или при выходе из лаунчера. HTTP без шифрования. Используйте только доверенную сеть.")
                .setNegativeButton("Закрыть доступ",(d,b)->stopStudio()).setPositiveButton("Скрыть",null).show();
        }catch(Exception e){
            stopStudio();
            android.widget.Toast.makeText(this,"Проверьте сеть и доступность порта 8787",android.widget.Toast.LENGTH_LONG).show();
        }
    }

    <T> T onUi(java.util.concurrent.Callable<T> job)throws Exception{
        java.util.concurrent.FutureTask<T> t=new java.util.concurrent.FutureTask<>(job);
        ui.post(t);
        try{return t.get(12,java.util.concurrent.TimeUnit.SECONDS);}
        catch(java.util.concurrent.ExecutionException e){
            if(e.getCause() instanceof java.util.ConcurrentModificationException)throw new java.util.ConcurrentModificationException();
            throw e;
        }finally{t.cancel(false);}
    }

    static byte[] jpeg(String uri){
        return android.util.Base64.decode(uri.substring(23),android.util.Base64.NO_WRAP);
    }
    static void checkImage(String uri,int w,int h){
        StudioOptions.require(uri.startsWith("data:image/jpeg;base64,")&&uri.length()<=(w==320?150000:1500000));
        byte[] bytes=jpeg(uri);
        BitmapFactory.Options bounds=new BitmapFactory.Options();
        bounds.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(bytes,0,bytes.length,bounds);
        StudioOptions.require("image/jpeg".equals(bounds.outMimeType)&&bounds.outWidth==w&&bounds.outHeight==h);
        bounds.inJustDecodeBounds=false;
        bounds.inSampleSize=w==320?1:8;
        Bitmap sample=BitmapFactory.decodeByteArray(bytes,0,bytes.length,bounds);
        StudioOptions.require(sample!=null);
        sample.recycle();
    }
    // Private app storage. Never accept a path from the browser.
    File media(String name) throws Exception{
        if(!name.matches("studio-[a-f0-9]{64}\\.jpg"))throw new java.io.IOException();
        return new File(getFilesDir(),name);
    }
    String saveJpeg(String data)throws Exception{
        if(data.isEmpty())return "";
        byte[] raw=jpeg(data);
        StringBuilder key=new StringBuilder("studio-");
        for(byte b:java.security.MessageDigest.getInstance("SHA-256").digest(raw))
            key.append(String.format(Locale.ROOT,"%02x",b&255));
        String name=key.append(".jpg").toString();
        File file=media(name);
        if(!file.exists()){
            File temp=File.createTempFile("photo",".part",getFilesDir());
            try{
                try(FileOutputStream out=new FileOutputStream(temp)){out.write(raw);}
                if(!temp.renameTo(file)&&!file.exists())throw new java.io.IOException();
            }finally{temp.delete();}
        }
        return name;
    }
    String readJpeg(String name)throws Exception{
        if(name.isEmpty())return "";
        File file=media(name);
        if(!file.exists())return "";
        byte[] bytes=java.nio.file.Files.readAllBytes(file.toPath());
        return "data:image/jpeg;base64,"+android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP);
    }
    void storeMedia(JSONObject cfg)throws Exception{
        cfg.put("photo",saveJpeg(cfg.getString("photo")));
        JSONArray album=cfg.optJSONArray("album");
        if(album!=null)for(int i=0;i<album.length();i++){
            JSONObject row=album.getJSONObject(i);
            row.put("src",saveJpeg(row.getString("src")));
        }
        JSONObject icons=cfg.getJSONObject("icons");
        for(String k:new ArrayList<>(keysOf(icons)))icons.put(k,saveJpeg(icons.getString(k)));
    }
    List<String> keysOf(JSONObject obj){
        List<String> keys=new ArrayList<>();
        java.util.Iterator<String> it=obj.keys();while(it.hasNext())keys.add(it.next());
        return keys;
    }
    void expandMedia(JSONObject cfg)throws Exception{
        cfg.put("photo",readJpeg(cfg.getString("photo")));
        JSONArray album=cfg.optJSONArray("album"),available=new JSONArray();
        if(album!=null)for(int i=0;i<album.length();i++){
            JSONObject row=album.getJSONObject(i);
            String photo=readJpeg(row.getString("src"));
            if(!photo.isEmpty())available.put(row.put("src",photo));
        }
        cfg.put("album",available);
        JSONObject icons=cfg.getJSONObject("icons");
        for(String k:keysOf(icons)){
            String uri=readJpeg(icons.getString(k));
            if(uri.isEmpty())icons.remove(k);else icons.put(k,uri);
        }
    }
    void cleanOldMedia(JSONObject cfg){
        Set<String> used=new HashSet<>();
        used.add(cfg.optString("photo"));
        JSONArray album=cfg.optJSONArray("album");
        if(album!=null)for(int i=0;i<album.length();i++)used.add(album.optJSONObject(i).optString("src"));
        JSONObject icons=cfg.optJSONObject("icons");
        for(String k:keysOf(icons))used.add(icons.optString(k));
        File[] files=getFilesDir().listFiles();
        if(files!=null)for(File file:files){
            String name=file.getName();
            if(name.matches("studio-[a-f0-9]{64}\\.jpg")&&!used.contains(name)
                &&System.currentTimeMillis()-file.lastModified()>86400000L)file.delete();
        }
    }
    void decodeBanners(JSONObject cfg,Map<String,Drawable> result) throws Exception{
        JSONObject icons=cfg.getJSONObject("icons");
        java.util.Iterator<String> it=icons.keys();
        while(it.hasNext()){
            String id=it.next();
            Bitmap b=BitmapFactory.decodeFile(media(icons.getString(id)).getPath());
            if(b!=null)result.put(id,new android.graphics.drawable.BitmapDrawable(getResources(),b));
        }
    }

    String jpegPreview(Bitmap b){
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG,78,out);
        return "data:image/jpeg;base64,"+android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP);
    }
    String previewIcon(AppEntry e){
        if(appPictures.containsKey(e.pkg))return appPictures.get(e.pkg);
        Drawable icon=e.banner!=null?e.banner:e.icon;
        if(icon==null)return "";
        Bitmap bmp=Bitmap.createBitmap(160,90,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(bmp);
        canvas.drawColor(0xff223533);
        android.graphics.Rect old=icon.copyBounds();
        try{
            if(e.banner!=null)icon.setBounds(0,0,160,90);else icon.setBounds(46,11,114,79);
            icon.draw(canvas);
            String encoded=jpegPreview(bmp);
            appPictures.put(e.pkg,encoded);
            return encoded;
        }catch(Exception ignored){return "";}
        finally{icon.setBounds(old);bmp.recycle();}
    }

    JSONObject snapshot()throws Exception{
        JSONObject list=new JSONObject();
        for(AppEntry e:apps.values())list.put(e.pkg,new JSONObject().put("name",e.label).put("img",previewIcon(e)));
        JSONObject config=new JSONObject();
        java.util.Iterator<String> keys=options.keys();
        while(keys.hasNext()){
            String k=keys.next();
            if(k.equals("icons")||k.equals("labels")){
                JSONObject values=new JSONObject(),old=options.getJSONObject(k);
                for(String id:apps.keySet())if(old.has(id))values.put(id,old.getString(id));
                config.put(k,values);
            }else if(k.equals("album"))config.put(k,new JSONArray(options.getJSONArray(k).toString()));
            else config.put(k,options.get(k));
        }
        config.put("dock",new JSONArray(dockPackages()));
        String bg="";
        if(config.optString("photo").isEmpty()){
            Drawable wall=(aOnTop?wallA:wallB).getDrawable();
            if(wall instanceof android.graphics.drawable.BitmapDrawable){
                Bitmap photo=((android.graphics.drawable.BitmapDrawable)wall).getBitmap();
                bg=jpegPreview(Bitmap.createScaledBitmap(photo,768,432,true));
            }
        }
        long time=prefs.getLong("weatherTime",0);
        JSONObject diag=new JSONObject().put("Версия","2.3.3 Studio").put("Android",android.os.Build.VERSION.RELEASE)
           .put("Память процесса",android.os.Debug.getPss()/1024+" МБ PSS")
           .put("Служба кнопок",RemoteService.connected?"Подключена":"Отключена").put("Последняя кнопка",RemoteService.lastButton).put("Разрешение часов",android.provider.Settings.canDrawOverlays(this)?"Есть":"Нет").put("Фото Bing",wallFiles.size()).put("Приложения",apps.size())
           .put("Погода",time==0?"Нет данных":new java.text.SimpleDateFormat("dd.MM HH:mm",Locale.ROOT).format(new java.util.Date(time)));
        return new JSONObject().put("model",android.os.Build.MODEL).put("revision",revision).put("config",config)
            .put("apps",list).put("background",bg).put("credit",creditView.getText().toString()).put("diag",diag);
    }

    long wallDelay(){return 1000L*options.optInt("period",90);}
    long weatherDelay(){return 60000L*options.optInt("weather",30);}
    String appName(AppEntry e){return options.optJSONObject("labels").optString(e.pkg,e.label);}
    int tileWidth(){int n=options.optInt("size",102);return "compact".equals(options.optString("theme"))?Math.min(n,86):n;}

    void style(){
        mainClock.setVisibility(options.optBoolean("showClock",true)?View.VISIBLE:View.GONE);
        mainClock.setTextSize(TypedValue.COMPLEX_UNIT_PX,dp(options.optInt("clock",86)));
        shadeLeft.setAlpha(options.optInt("dim",80)/100f);
        shadeBottom.setAlpha(shadeLeft.getAlpha());
        focusLabel.setVisibility(overlay.getVisibility()!=View.VISIBLE&&options.optBoolean("caption",true)?View.VISIBLE:View.INVISIBLE);
        forecastView.setVisibility(options.optBoolean("forecast",true)?View.VISIBLE:View.GONE);
        creditView.setVisibility(options.optBoolean("credits",true)&&creditView.length()>0?View.VISIBLE:View.GONE);
        creditView.getBackground().setAlpha(255);
        Drawable wall=(aOnTop?wallA:wallB).getDrawable();
        if(wall instanceof android.graphics.drawable.BitmapDrawable)contrast(((android.graphics.drawable.BitmapDrawable)wall).getBitmap());
        glass();
    }

    void glass(){
        if(!"glass".equals(options.optString("theme"))){dock.setClipToOutline(false);dock.setBackground(null);glassSample=null;return;}
        Drawable current=(aOnTop?wallA:wallB).getDrawable();
        if(current instanceof android.graphics.drawable.BitmapDrawable){
            Bitmap b=((android.graphics.drawable.BitmapDrawable)current).getBitmap();
            Bitmap tiny=Bitmap.createScaledBitmap(b,48,27,true);
            glassSample=Bitmap.createBitmap(tiny,2,21,44,5);
        }
        GradientDrawable shine=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0x68FFFFFF,0x12FFFFFF,0x38FFFFFF});
        shine.setCornerRadius(dp(22));
        shine.setStroke(Math.max(1,dp(1)),0x90FFFFFF);
        GradientDrawable shade=new GradientDrawable();
        shade.setColor(Color.argb(45+options.optInt("glass")*2,9,24,28));
        shade.setCornerRadius(dp(22));
        if(glassSample==null)dock.setBackground(new android.graphics.drawable.LayerDrawable(new Drawable[]{shade,shine}));
        else{
            android.graphics.drawable.BitmapDrawable bg=new android.graphics.drawable.BitmapDrawable(getResources(),glassSample);
            bg.setFilterBitmap(true);
            bg.setGravity(Gravity.FILL);
            dock.setBackground(new android.graphics.drawable.LayerDrawable(new Drawable[]{bg,shade,shine}));
        }
        roundClip(dock,dp(22));
    }

    void applyStudio(JSONObject next,Map<String,Drawable> icons)throws Exception{
        JSONObject old=options;
        boolean location=false;
        for(String k:new String[]{"city","lat","lon","source"})location|=!old.get(k).equals(next.get(k));
        JSONArray selected=next.getJSONArray("dock");
        List<String> names=new ArrayList<>();
        for(int i=0;i<selected.length();i++)names.add(selected.getString(i));
        String packages=android.text.TextUtils.join(",",names);
        SharedPreferences.Editor change=prefs.edit().putString("studio",next.toString()).putString("dock",packages);
        if(location)change.remove("weather").remove("weatherTime").remove("hours");
        change.apply();
        moveDraft=null;options=next;
        revision++;
        customBanners.clear();customBanners.putAll(icons);
        style();
        buildDock();
        ((BaseAdapter)grid.getAdapter()).notifyDataSetChanged();
        ui.removeCallbacks(weatherTick);
        renderWeather();
        weatherTick.run();
        ui.removeCallbacks(wallTick);
        ui.removeCallbacks(refreshTick);
        wallEpoch++;
        if(kenBurns!=null)kenBurns.cancel();
        if(!old.optString("photo").equals(next.optString("photo"))||next.optBoolean("useAlbum")!=old.optBoolean("useAlbum")
                || next.optBoolean("onlyStars")!=old.optBoolean("onlyStars")
                || !old.optString("album","[]").equals(next.optString("album","[]"))){
            albumIndex=-1;
            wallA.animate().cancel();wallB.animate().cancel();
            wallA.setImageDrawable(null);wallB.setImageDrawable(null);
            glassSample=null;glass();
            creditView.setVisibility(View.GONE);
            showNextWall();
        }else{
            ImageView front=aOnTop?wallA:wallB;
            if(front.getDrawable()==null)showNextWall();else animateWall(front);
        }
        ui.postDelayed(wallTick,wallDelay());
        refreshWallsIfStale();
    }


    private int albumIndex=-1;
    private String previousWall="";
    private List<String> moveDraft;
    private int moveIndex;
    private boolean screenWasOff;
    private long wakePendingUntil;
    private final BroadcastReceiver wakeEvents=new BroadcastReceiver(){
        @Override public void onReceive(Context ctx,Intent i){
            if(Intent.ACTION_SCREEN_OFF.equals(i.getAction())){
                screenWasOff=true;floating.hide();cancelAuto();
            }else if(screenWasOff){
                screenWasOff=false;
                if(visible) scheduleAuto("wake");
                else {wakePendingUntil=android.os.SystemClock.elapsedRealtime()+1800L;floating.show(options);}
            }
        }
    };
    void cancelAuto(){ui.removeCallbacks(autoRun);}
    private String pendingApp="";
    final Runnable autoRun=()->{
        if(!visible||!hasWindowFocus()||studio!=null||overlay.getVisibility()==View.VISIBLE)return;
        AppEntry e=apps.get(pendingApp);
        if(e!=null)launch(e);
    };
    void scheduleAuto(String key){
        cancelAuto();
        String last=prefs.getString("recent","").split(",")[0];
        pendingApp=Rules.target(options.optString(key),last,apps.keySet());
        if(!pendingApp.isEmpty()){
            toast("Через 4 секунды откроется "+appName(apps.get(pendingApp))+". Любая кнопка отменяет запуск");
            ui.postDelayed(autoRun,4000);
        }
    }
    void checkBoot(){
        int now=android.provider.Settings.Global.getInt(getContentResolver(),"boot_count",-1);
        int last=prefs.getInt("bootSeen",-1);
        if(now>=0)prefs.edit().putInt("bootSeen",now).apply();
        if(Rules.newBoot(now,last))scheduleAuto("boot");
    }
    void toast(String msg){android.widget.Toast.makeText(this,msg,android.widget.Toast.LENGTH_SHORT).show();}
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        int k=event.getKeyCode();
        boolean down=event.getAction()==KeyEvent.ACTION_DOWN;
        if(down)cancelAuto();
        if(overlay.getVisibility()==View.VISIBLE){
            if(k==KeyEvent.KEYCODE_MENU){
                if(down&&event.getRepeatCount()==0)closeOverlay();
                return true;
            }
            if(k==KeyEvent.KEYCODE_DPAD_LEFT||k==KeyEvent.KEYCODE_DPAD_RIGHT||
               k==KeyEvent.KEYCODE_DPAD_UP||k==KeyEvent.KEYCODE_DPAD_DOWN){
                if(!grid.hasFocus())focusOverlay();
                if(grid.getCount()>0)grid.dispatchKeyEvent(event);
                return true;
            }
            return super.dispatchKeyEvent(event);
        }
        if(moveDraft!=null){
            if(down&&event.getRepeatCount()==0){
                int dest=moveIndex+(k==KeyEvent.KEYCODE_DPAD_LEFT?-1:k==KeyEvent.KEYCODE_DPAD_RIGHT?1:0);
                if(k==KeyEvent.KEYCODE_DPAD_CENTER||k==KeyEvent.KEYCODE_ENTER||k==KeyEvent.KEYCODE_BACK){
                    if(k!=KeyEvent.KEYCODE_BACK)saveDock(moveDraft);
                    moveDraft=null;buildDock();return true;
                }
                if(dest>=0&&dest<moveDraft.size()){
                    Collections.swap(moveDraft,dest,moveIndex);moveIndex=dest;buildDock();
                    dock.getChildAt(moveIndex).requestFocus();focusLabel.setText("←  "+appName(apps.get(moveDraft.get(moveIndex)))+"  →");
                }
            }
            return true;
        }
        if(down&&event.getRepeatCount()==0&&overlay.getVisibility()!=View.VISIBLE){
            if(k==KeyEvent.KEYCODE_DPAD_UP&&options.optBoolean("recent",true)){recents();return true;}
            if(k==KeyEvent.KEYCODE_DPAD_DOWN){homeMenu();return true;}
        }
        return super.dispatchKeyEvent(event);
    }
    void recents(){
        List<AppEntry> items=new ArrayList<>();List<String> labels=new ArrayList<>();
        List<AppEntry> available=visibleApps();
        for(String id:prefs.getString("recent","").split(",")){
            AppEntry e=apps.get(id);
            if(e!=null&&available.contains(e)){items.add(e);labels.add(appName(e));}
        }
        if(items.isEmpty()){toast("Здесь появятся приложения, открытые через Minimal Home");return;}
        new android.app.AlertDialog.Builder(this).setTitle("Недавние приложения")
            .setItems(labels.toArray(new String[0]),(d,n)->launch(items.get(n)))
            .setNegativeButton("Очистить",(d,n)->prefs.edit().remove("recent").apply()).show();
    }
    void tileMenu(AppEntry e,int index){
        new android.app.AlertDialog.Builder(this).setTitle(appName(e))
            .setItems(new String[]{"Открыть","Переместить","Убрать из избранного","Переименовать","Об приложении"},(d,n)->{
                List<String> ids=dockPackages();
                if(!ids.contains(e.pkg))return;
                if(n==0)launch(e);
                if(n==1){
                    moveDraft=ids;moveIndex=ids.indexOf(e.pkg);
                    focusLabel.setText("←  "+appName(e)+"  →");
                    toast("Стрелки для перемещения, OK сохраняет, Назад отменяет");
                }
                if(n==2){ids.remove(e.pkg);saveDock(ids);buildDock();}
                if(n==3){
                    android.widget.EditText edit=new android.widget.EditText(this);
                    edit.setText(appName(e));edit.setSelectAllOnFocus(true);edit.setSingleLine();
                    edit.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(36)});
                    new android.app.AlertDialog.Builder(this).setTitle("Название плитки").setView(edit)
                        .setNegativeButton("Отмена",null).setPositiveButton("Сохранить",(dialog,id)->{
                            try{
                                JSONObject next=new JSONObject(options.toString());
                                String v=edit.getText().toString().trim();
                                if(v.isEmpty())next.getJSONObject("labels").remove(e.pkg);
                                else next.getJSONObject("labels").put(e.pkg,v);
                                localOptions(next);
                            }catch(Exception err){toast("Не удалось сохранить название");}
                        }).show();
                }
                if(n==4)try{startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:"+e.pkg)));}catch(Exception err){toast("Сведения недоступны");}
            }).show();
    }
    void localOptions(JSONObject next)throws Exception{
        next.put("dock",new JSONArray(dockPackages()));
        applyStudio(next,new LinkedHashMap<>(customBanners));
    }
    final Updater updater = new Updater(this);
    void homeMenu(){
        String[] toggles={"motion","horizontal","adaptive","credits","recent","forecast","showClock","blockAll"};
        String[] rows={"Следующее фото","Приближение","Горизонтальное движение","Адаптивное затемнение","Подпись фото","Недавние приложения","Прогноз","Часы","Отключить 6 нижних кнопок","Веб-доступ","Служба кнопок пульта","Часы поверх приложений"+(options.optBoolean("floatOn")?"   ✓":""),"Проверить обновления"};
        for(int i=0;i<toggles.length;i++)rows[i+1]+=(options.optBoolean(toggles[i],i>=4&&i<7)?"   ✓":"");
        new android.app.AlertDialog.Builder(this).setTitle("Minimal Home").setItems(rows,(dlg,k)->{
            if(k==0){if(options.optString("photo").isEmpty())showNextWall();else toast("Сейчас закреплена фотография");return;}
            if(k==9){studioDialog();return;}
            if(k==12){updater.check();return;}
            if(k==11){
                try{
                    boolean enable=!options.optBoolean("floatOn");
                    JSONObject next=new JSONObject(options.toString()).put("floatOn",enable);
                    localOptions(next);
                    if(enable&&!android.provider.Settings.canDrawOverlays(this))
                        startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,android.net.Uri.parse("package:"+getPackageName())));
                }catch(Exception e){toast("Проверьте разрешение поверх других приложений в настройках TCL");}
                return;
            }
            if(k==10){try{startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));}
                catch(Exception e){toast("Откройте специальные возможности в настройках TCL");}return;}
            try{
                JSONObject next=new JSONObject(options.toString());
                String key=toggles[k-1];next.put(key,!options.optBoolean(key,k>=5&&k<8));
                localOptions(next);
                if(key.equals("blockAll")&&next.optBoolean(key)&&!RemoteService.connected)
                    toast("Включите службу кнопок в специальных возможностях");
            }catch(Exception err){toast("Не удалось применить настройки");}
        }).show();
    }

    String albumPhoto(){
        if(!options.optBoolean("useAlbum"))return "";
        JSONArray list=options.optJSONArray("album");
        if(list==null)return "";
        List<Integer> choices=new ArrayList<>();
        int hour=java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        for(int i=0;i<list.length();i++){
            JSONObject row=list.optJSONObject(i);
            if(row==null||row.optBoolean("skip")||options.optBoolean("onlyStars")&&!row.optBoolean("star"))continue;
            if(Rules.active(row.optString("period","all"),hour)&&new File(getFilesDir(),row.optString("src")).isFile())choices.add(i);
        }
        albumIndex=Rules.next(albumIndex,choices);
        return albumIndex<0?"":list.optJSONObject(albumIndex).optString("src");
    }
    void contrast(Bitmap b){
        if(!options.optBoolean("adaptive"))return;
        int left=0,bottom=0,right=0;
        for(int i=0;i<12;i++){
            int x=b.getWidth()*(i+1)/14;
            left+=luma(b.getPixel(x/3,b.getHeight()*(2+i%5)/14));
            bottom+=luma(b.getPixel(x,b.getHeight()*11/13));
            right+=luma(b.getPixel(b.getWidth()*2/3+x/3,b.getHeight()/9));
        }
        float base=options.optInt("dim",80)/100f;
        shadeLeft.setAlpha(Math.min(1f,base*(0.6f+left/3000f)));
        shadeBottom.setAlpha(Math.min(1f,base*(0.6f+bottom/3000f)));
        creditView.getBackground().setAlpha(Math.min(255,120+right/23));
    }
    int luma(int p){return (Color.red(p)*3+Color.green(p)*6+Color.blue(p))/10;}

    static final class WeatherIcon extends Drawable{
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final String type;
        WeatherIcon(String x){type=x;paint.setColor(Color.WHITE);paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.7f);paint.setStrokeCap(Paint.Cap.ROUND);}
        @Override public void draw(Canvas c){
            c.save();c.translate(getBounds().left,getBounds().top);c.scale(getBounds().width()/32f,getBounds().height()/32f);
            boolean sun=type.contains("☀")||type.contains("🌤")||type.contains("⛅");
            if(type.contains("🌙")){
                android.graphics.Path path=new android.graphics.Path();
                path.moveTo(20,4);path.cubicTo(1,1,1,31,22,27);path.quadTo(28,25,29,20);
                path.cubicTo(17,24,12,10,20,4);c.drawPath(path,paint);
            }else if(type.contains("☀")){
                c.drawCircle(16,16,6,paint);
                for(int i=0;i<8;i++){c.drawLine(16,3,16,6,paint);c.rotate(45,16,16);}
            }else{
                if(sun)c.drawArc(new android.graphics.RectF(14,3,28,17),190,195,false,paint);
                android.graphics.Path path=new android.graphics.Path();path.moveTo(8,21);
                path.cubicTo(0,21,0,11,8,11);path.cubicTo(10,2,23,4,23,12);
                path.cubicTo(31,11,32,21,24,21);path.close();c.drawPath(path,paint);
                if(type.contains("🌫")){c.drawLine(6,25,26,25,paint);c.drawLine(10,29,22,29,paint);}
                if(type.contains("🌨")){for(int i=9;i<=23;i+=7)c.drawCircle(i,26,1,paint);}
                if(type.contains("🌧")||type.contains("🌦"))for(int i=10;i<=24;i+=7)c.drawLine(i,24,i-2,28,paint);
                if(type.contains("⛈")){c.drawLine(18,21,14,25,paint);c.drawLine(14,25,19,25,paint);c.drawLine(19,25,15,30,paint);}
            }
            c.restore();
        }
        @Override public void setAlpha(int a){paint.setAlpha(a);}
        @Override public void setColorFilter(android.graphics.ColorFilter f){paint.setColorFilter(f);}
        @Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
    }

    // ---------------------------------------------------------------- glyphs

    /** Простые векторные значки для кнопок «Все приложения» и «Настройки». */
    static class GlyphView extends View {
        static final int GRID = 0, GEAR = 1;
        final int kind;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        GlyphView(Context c, int kind) {
            super(c);
            this.kind = kind;
            p.setColor(Color.WHITE);
        }

        void setDark(boolean dark) {
            p.setColor(dark ? 0xFF111111 : Color.WHITE);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, s = getWidth() / 52f;
            if (kind == GRID) {
                p.setStyle(Paint.Style.FILL);
                for (int i = -1; i <= 1; i++)
                    for (int j = -1; j <= 1; j++) c.drawCircle(cx + i * 8 * s, cy + j * 8 * s, 2.6f * s, p);
            } else {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2.4f * s);
                p.setStrokeCap(Paint.Cap.ROUND);
                c.drawCircle(cx, cy, 8 * s, p);
                c.drawCircle(cx, cy, 3.2f * s, p);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    c.drawLine(cx + (float) Math.cos(a) * 9.5f * s, cy + (float) Math.sin(a) * 9.5f * s,
                            cx + (float) Math.cos(a) * 12.5f * s, cy + (float) Math.sin(a) * 12.5f * s, p);
                }
            }
        }
    }
}
