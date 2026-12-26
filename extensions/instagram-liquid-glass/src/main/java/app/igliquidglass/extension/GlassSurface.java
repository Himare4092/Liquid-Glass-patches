package app.igliquidglass.extension;

import android.content.Context;
import android.content.res.Resources;
import android.util.SparseArray;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * All Instagram UI surfaces eligible for independent Liquid Glass rendering and per-surface tuning.
 */
public enum GlassSurface {
    NAV_BAR(
            "nav_bar",
            "ナビゲーションバー",
            "Bottom Navigation Bar",
            CornerMode.PILL,
            28f,
            true,
            new String[]{
                    "tab_bar",
                    "ls_nav_bar"
            }
    ),
    TOP_HEADER(
            "top_header",
            "上部ヘッダー / アクションバー",
            "Top Header & Action Bar",
            CornerMode.BOTTOM_ROUNDED,
            22f,
            true,
            new String[]{
                    "action_bar_container",
                    "action_bar_wrapper",
                    "main_feed_action_bar_container",
                    "explore_action_bar_container",
                    "profile_action_bar",
                    "clips_action_bar",
                    "clips_viewer_action_bar",
                    "newsfeed_action_bar_container"
            }
    ),
    CHAT_HEADER(
            "chat_header",
            "DM / チャットヘッダー",
            "DM & Chat Header",
            CornerMode.BOTTOM_ROUNDED,
            22f,
            true,
            new String[]{
                    "direct_thread_header",
                    "direct_inbox_action_bar",
                    "direct_thread_action_bar_left_aligned_container",
                    "direct_channel_action_bar"
            }
    ),
    CHAT_COMPOSER(
            "chat_composer",
            "DM メッセージ入力バー",
            "DM Message Composer",
            CornerMode.PILL,
            26f,
            true,
            new String[]{
                    "row_thread_composer_textarea_container",
                    "row_thread_composer_controls_container",
                    "row_thread_composer_bottom_container"
            }
    ),
    REPLY_COMPOSER(
            "reply_composer",
            "コメント・ストーリー返信バー",
            "Comment & Story Reply Bar",
            CornerMode.PILL,
            24f,
            true,
            new String[]{
                    "layout_comment_composer_container",
                    "layout_comment_composer_edittext_container",
                    "comment_composer_parent_updated",
                    "reel_viewer_message_composer_container",
                    "reel_viewer_message_composer",
                    "iglive_comment_composer_container"
            }
    ),
    SEARCH_BAR(
            "search_bar",
            "検索バー",
            "Search Bar",
            CornerMode.PILL,
            24f,
            true,
            new String[]{
                    "direct_search_bar_container",
                    "floating_search_bar_fill",
                    "action_bar_search_edit_text",
                    "search_edit_text",
                    "layout_bottom_searchbar",
                    "friending_search_bar"
            }
    ),
    BOTTOM_SHEET(
            "bottom_sheet",
            "ボトムシート / メニュー",
            "Bottom Sheets & Menus",
            CornerMode.TOP_ROUNDED,
            26f,
            true,
            new String[]{
                    "bottom_sheet_container",
                    "bottom_sheet_container_view",
                    "compose_bottom_sheet_container"
            }
    ),
    FLOATING_PILLS(
            "floating_pills",
            "タブバー・フローティングピル",
            "Tab Bars & Floating Pills",
            CornerMode.ALL_ROUNDED,
            20f,
            true,
            new String[]{
                    "fixed_tab_bar",
                    "media_tab_bar",
                    "chips_tab_bar_container",
                    "floating_button_background",
                    "floating_button_picker",
                    "emoji_reaction_bar"
            }
    );

    public enum CornerMode {
        PILL,
        ALL_ROUNDED,
        TOP_ROUNDED,
        BOTTOM_ROUNDED
    }

    public final String key;
    public final String displayNameJa;
    public final String displayNameEn;
    public final CornerMode cornerMode;
    public final float defaultCornerDp;
    public final boolean defaultEnabled;
    public final String[] resourceNames;

    private static volatile SparseArray<GlassSurface> cachedIdToSurface;
    private static volatile Map<String, Integer> cachedExtraIds;

    GlassSurface(
            String key,
            String displayNameJa,
            String displayNameEn,
            CornerMode cornerMode,
            float defaultCornerDp,
            boolean defaultEnabled,
            String[] resourceNames
    ) {
        this.key = key;
        this.displayNameJa = displayNameJa;
        this.displayNameEn = displayNameEn;
        this.cornerMode = cornerMode;
        this.defaultCornerDp = defaultCornerDp;
        this.defaultEnabled = defaultEnabled;
        this.resourceNames = resourceNames;
    }

    /**
     * Dynamically resolves Instagram view IDs by name once at runtime so updates / R8 shifts never break bindings.
     */
    public static SparseArray<GlassSurface> getIdToSurfaceMap(Context context) {
        SparseArray<GlassSurface> map = cachedIdToSurface;
        if (map != null) {
            return map;
        }
        synchronized (GlassSurface.class) {
            if (cachedIdToSurface != null) {
                return cachedIdToSurface;
            }
            SparseArray<GlassSurface> built = new SparseArray<>();
            Resources res = context.getResources();
            String pkg = context.getPackageName();
            for (GlassSurface surface : values()) {
                for (String name : surface.resourceNames) {
                    int id = res.getIdentifier(name, "id", pkg);
                    if (id != 0 && built.get(id) == null) {
                        built.put(id, surface);
                    }
                }
            }
            cachedIdToSurface = built;
            return built;
        }
    }

    public static int resolveId(Context context, String name) {
        Map<String, Integer> extras = cachedExtraIds;
        if (extras == null) {
            synchronized (GlassSurface.class) {
                if (cachedExtraIds == null) {
                    cachedExtraIds = Collections.synchronizedMap(new HashMap<String, Integer>());
                }
                extras = cachedExtraIds;
            }
        }
        Integer cached = extras.get(name);
        if (cached != null) {
            return cached;
        }
        int id = context.getResources().getIdentifier(name, "id", context.getPackageName());
        extras.put(name, id);
        return id;
    }
}
