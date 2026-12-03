package dev.cloudstream.next.trakt;

import android.content.Context;
import com.lagradost.cloudstream3.plugins.Plugin;

/** Optional .cs3 extension; the host contains no dependency on this class or Trakt HTTP. */
public final class TraktTrackingExtension extends Plugin {
    private TraktTrackingProvider provider;
    @Override public void load(Context context) {
        provider = new TraktTrackingProvider(context);
        registerTrackingProvider(provider);
    }
    @Override public void beforeUnload() { if(provider!=null)provider.close(); }
}
