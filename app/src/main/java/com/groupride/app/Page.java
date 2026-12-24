package com.groupride.app;

import android.view.View;

/** One tab of the app. */
interface Page {
    View view();

    /** Called about once a second during a ride, and whenever the page is shown. */
    void update();

    /** Returns true if the page itself had something to go back from. */
    boolean back();
}
