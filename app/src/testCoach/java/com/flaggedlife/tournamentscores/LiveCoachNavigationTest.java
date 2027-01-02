package com.flaggedlife.tournamentscores;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@LooperMode(LooperMode.Mode.PAUSED)
public class LiveCoachNavigationTest {
    private static Button connectionButton(View view) {
        if(view instanceof Button && "Live referee scoreboard".contentEquals(((Button)view).getText())) return (Button)view;
        if(view instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++) {
                Button match=connectionButton(group.getChildAt(i));
                if(match!=null)return match;
            }
        }
        return null;
    }

    @Test public void coachCanOpenOriginalLiveScoreboardFromHome() {
        try(var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity=controller.get();
            assertTrue(activity.getPackageName().endsWith("gametimecoach"));
            // Test the authenticated home screen, independently of password setup.
            ReflectionHelpers.setField(activity,"appUnlocked",true);
            ReflectionHelpers.callInstanceMethod(activity,"render",ReflectionHelpers.ClassParameter.from(boolean.class,false));
            Button live=connectionButton(activity.findViewById(android.R.id.content));
            assertNotNull("Coach live connection must be visible without opening a menu",live);
            assertTrue(live.isEnabled());
            assertEquals(View.VISIBLE,live.getVisibility());
            assertTrue(live.performClick());
            Intent launched=Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(launched);
            assertEquals(LiveCoachActivity.class.getName(),launched.getComponent().getClassName());
        }
    }
}
