package fi.gtrxac.discord.core.model;

import java.util.Vector;

import cc.nnproject.json.JSONArray;
import cc.nnproject.json.JSONObject;

/**
 * A reaction on a message: an emoji with a count of users who reacted with it.
 */
public class Reaction {
    public int count;
    public boolean me;
    public String name;  // unicode emoji character, or custom emoji name
    public String id;  // null for standard (unicode) emoji
    public boolean animated;

    public boolean isCustom() {
        return id != null;
    }

    /**
     * Text used in the reaction API route, without URL encoding.
     * For standard emoji this is the emoji character itself; for custom emoji
     * it is "name:id".
     */
    public String getApiName() {
        if (isCustom()) return name + ":" + id;
        return name;
    }

    /**
     * Text shown when the emoji image cannot be displayed.
     */
    public String getFallbackName() {
        if (isCustom()) return name;
        return name;
    }

    public static Vector<Reaction> parseList(JSONArray arr) {
        if (arr == null) return null;

        Vector<Reaction> result = new Vector<Reaction>();

        for (int i = 0; i < arr.size(); i++) {
            try {
                result.addElement(new Reaction(arr.getObject(i)));
            }
            catch (Exception e) {
                e.printStackTrace();
            }
        }

        return result.size() > 0 ? result : null;
    }

    public Reaction(JSONObject data) {
        count = data.getInt("count", 0);
        me = data.getBoolean("me", false);
        animated = data.getBoolean("animated", false);

        JSONObject emoji = data.getObject("emoji");
        name = emoji.getString("name", "?");
        id = emoji.getString("id", null);

        // Discord uses the unicode emoji character as the name of standard emoji
        if (name == null) name = "?";
    }

    /**
     * Create a reaction for a unicode emoji that the user wants to add to a message.
     */
    public Reaction(String emojiName) {
        name = emojiName;
        id = null;
        count = 0;
        me = false;
        animated = false;
    }
}
