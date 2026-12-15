package com.cookiebuild.buildbattles.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;
import java.util.concurrent.atomic.AtomicInteger;

import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.impl.FormDefinitions;
import org.junit.jupiter.api.Test;

import com.cookiebuild.buildbattles.gallery.PostgresBuildGalleryRepository.OwnerPage;
import com.cookiebuild.buildbattles.gallery.PostgresBuildGalleryRepository.Recent;
import com.cookiebuild.buildbattles.ui.MyBuildsMenu.Action;

class MyBuildsMenuTest {
    private static final String HOST = "cookie-build.com";

    @Test void javaSlotsAndBedrockButtonsHaveIdenticalActionsAndNoAutomaticPublication() throws Exception {
        var page = MyBuildsMenu.model(null, new OwnerPage(false, List.of(
                new Recent("Tower", 50, null), new Recent("Boat", 25, "Example"))), HOST, false);
        assertTrue(page.status().contains("Public"));
        assertTrue(page.notice().contains("only affects new builds"));
        assertNull(page.atSlot(10).url());
        assertTrue(page.atSlot(10).detail().contains("Private"));
        assertEquals(HOST + "/b/Example", page.atSlot(11).url());
        assertEquals(Action.PRIVATE, page.atSlot(20).action());
        assertEquals(Action.PUBLIC, page.atSlot(22).action());
        assertEquals(Action.CLOSE, page.atSlot(24).action());
        assertNull(page.atSlot(31));
        var selected = new ArrayList<MyBuildsMenu.Button>();
        int[] slots = {10, 11, 20, 22, 24};
        for (int i = 0; i < slots.length; i++) {
            SimpleForm form = MyBuildsMenu.BedrockPage.form(page, selected::add, () -> fail("unexpected close"));
            assertEquals(5, form.buttons().size());
            assertTrue(form.content().contains(page.status()));
            assertTrue(form.content().contains(page.notice()));
            assertFalse(form.content().contains("/bb"));
            FormDefinitions.instance().definitionFor(form).handleFormResponse(form, Integer.toString(i));
            assertEquals(page.atSlot(slots[i]), selected.get(i));
        }
    }

    @Test void emptyPageStillHasExplicitChoicesAndCloseOrMalformedReplyNeverSelectsOne() throws Exception {
        var page = MyBuildsMenu.model(null, new OwnerPage(true, List.of()), HOST, false);
        assertTrue(page.status().contains("Private"));
        assertEquals(3, page.buttons().size());
        var closed = new AtomicInteger();
        for (String response : List.of("null", "42")) {
            SimpleForm form = MyBuildsMenu.BedrockPage.form(page, b -> fail("unexpected action"), closed::incrementAndGet);
            FormDefinitions.instance().definitionFor(form).handleFormResponse(form, response);
        }
        assertEquals(2, closed.get());
    }

    @Test void pendingPrivacyRequestNeverExposesOldPublicLinkOrClaimsSuccess() {
        var page = MyBuildsMenu.model(null, new OwnerPage(false,
                List.of(new Recent("Boat", 25, "Example"))), HOST, true);
        assertTrue(page.status().contains("unconfirmed"));
        assertTrue(page.atSlot(10).detail().contains("unconfirmed"));
        assertNull(page.atSlot(10).url());
    }

    @Test void everySupportedLocaleHasTheControlsAndNotice() {
        for (String tag : List.of("fr", "en", "pt-BR", "es", "de", "it", "bg", "hi", "pa")) {
            var messages = ResourceBundle.getBundle("buildbattles_messages", Locale.forLanguageTag(tag));
            for (String key : List.of("mine", "public", "private", "detail", "publish_new", "choose_private",
                    "status.on", "status.off", "unconfirmed", "consent", "empty")) {
                assertFalse(messages.getString("bb.gallery." + key).isBlank(), tag + " " + key);
            }
        }
    }
}
