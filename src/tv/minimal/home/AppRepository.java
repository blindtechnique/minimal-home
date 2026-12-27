package tv.minimal.home;

import android.content.*;
import android.content.pm.*;
import java.text.Collator;
import java.util.*;
import org.json.*;
import static tv.minimal.home.MainActivity.*;

final class AppRepository {
    private final MainActivity home;
    AppRepository(MainActivity home){this.home=home;}

    Map<String,AppEntry> loadApps() {
        PackageManager pm = home.getPackageManager();
        Map<String,AppEntry> apps=new LinkedHashMap<>();
        List<ResolveInfo> all = new ArrayList<>();
        all.addAll(pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0));
        all.addAll(pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0));
        for (ResolveInfo ri : all) {
            ActivityInfo ai = ri.activityInfo;
            if (ai.packageName.equals(home.getPackageName()) || apps.containsKey(ai.packageName)) continue;
            try {
            AppEntry e = new AppEntry();
            e.pkg = ai.packageName;
            e.component = new ComponentName(ai.packageName, ai.name);
            e.label = String.valueOf(ri.loadLabel(pm));
            e.banner = ai.loadBanner(pm);
            if (e.banner == null) e.banner = ai.applicationInfo.loadBanner(pm);
            if(e.banner==null)e.icon = ri.loadIcon(pm);
            apps.put(e.pkg, e);
            } catch(RuntimeException removed) { /* Package changed during enumeration. */ }
        }
        List<AppEntry> sorted = new ArrayList<>(apps.values());
        final Collator c = Collator.getInstance(new Locale("ru"));
        Collections.sort(sorted, (a, b) -> c.compare(a.label, b.label));
        apps.clear();
        for (AppEntry e : sorted) apps.put(e.pkg, e);
        return apps;
    }

}
