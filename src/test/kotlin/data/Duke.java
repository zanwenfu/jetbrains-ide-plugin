package data;

import java.util.ArrayList;

/**
 * Represents a robot which can react to different commands.
 */
public class Duke {
    private static String hello = "Hello from\n" + " ____        _        \n"
            + "|  _ \\ _   _| | _____ \n"
            + "| | | | | | | |/ / _ \\\n"
            + "| |_| | |_| |   <  __/\n"
            + "|____/ \\__,_|_|\\_\\___|\n";

    private ArrayList<String> arrayList = new ArrayList<>();
    private int num = 1;

    /**
     * Returns a String representation of the hello greeting command.
     *
     * @return String
     */
    public static String greet() {
        return hello;
    }

    /**
     * Returns a String representation of the command list.
     *
     * @return String
     */
    public String getList() {
        String list = "";
        for (int k = 1; k < arrayList.size() + 1; k++) {
            list += k + "." + arrayList.get(k - 1) + "\n";
        }
        return list;
    }
}