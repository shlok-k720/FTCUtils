package com.rmsftc.utils.ftc.dashboard;

import java.util.List;

/**
 * The dashboard's page registry as seen by pages and robot code:
 * list/look up pages and drive browser navigation.
 */
public interface PageControl {

    /** All pages, in sidebar order. A snapshot; safe to iterate. */
    List<Page> pages();

    /** The page with this id, or {@code null}. */
    Page page(String id);

    /** Tells every connected browser to show the given page. */
    void navigate(String pageId);

    /** Tells every connected browser to load {@code url}. */
    void redirect(String url);

    /** Id of the page shown at {@code /}, or {@code null} if none is set. */
    String homePageId();

    /** The home page, or {@code null}. */
    default Page homePage() {
        String id = homePageId();
        return id == null ? null : page(id);
    }
}
