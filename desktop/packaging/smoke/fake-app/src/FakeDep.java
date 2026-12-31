package app.ftbtv.desktop;

/** Lives in a second jar, to check that every classpath entry from ftbtv.cfg is used. */
public class FakeDep {
    public static String hello() { return "from second jar"; }
}
