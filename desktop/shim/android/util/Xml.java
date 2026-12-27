package android.util;

import org.xmlpull.v1.XmlPullParser;

/** Android reads XML with kXML; so does the computer app. */
public final class Xml {
    private Xml() { }
    public static XmlPullParser newPullParser() { return new org.kxml2.io.KXmlParser(); }
}
