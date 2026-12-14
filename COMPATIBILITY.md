# Keeping updates compatible

Every release of Phone TV installs over the one before it and carries on with
what was saved. These are the rules that keep that true.

## What never changes

- **The application id** (`com.kinglifer.tvlauncher`) and **the signing key**.
  Change either and Android treats the update as a different app.
- **The version code only goes up.**
- **The lowest Android version supported** (7.1) is not raised without a
  release that says so first.

## Saved data

- A reader must accept everything an earlier version wrote. New fields are
  read with a default; a field is never made required after the fact.
- One unreadable entry is skipped. It never costs the rest of the file.
- A file that can't be read at all is set aside with `.damaged` on its name,
  not overwritten.
- A setting keeps its name and its type. A setting that needs a different
  type gets a new name, and the old one is read once and carried over.
- A cache may be thrown away and rebuilt (the guide's name matches are, when
  the matching rule changes). Nothing the user made is ever a cache.
- A setup file or a household exchange from an older version is merged,
  never refused; anything it doesn't mention is left as it is.

## New behaviour

- A change to how something looks or works that people may not want comes
  with a switch to put it back.
- A feature is not removed.

## Downloads and plug-ins

- A device running the complete app is always updated with the complete
  download. The complete download never changes what it carries (the formats
  and torrent plug-ins); a new plug-in is published only as a plug-in.
- A device that added a plug-in the complete download doesn't carry (the
  second engine) is updated as base app and plug-ins. A plug-in not made for
  its processor is left out, never swapped for something else.
- Older versions read `version.json` the same way as before: new plug-ins are
  new entries under `plugIns`, and nothing existing is renamed or moved.

## Uninstalling

The app marks its data as worth keeping, so on Android 10 and later the
system's uninstall box offers "Keep app data". Settings › System › Uninstall
Phone TV explains the choice; Erase everything clears the device without
uninstalling.
