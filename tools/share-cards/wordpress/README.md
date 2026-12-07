# Share cards on a WordPress site

`phone-tv-share-cards` is a small WordPress plugin. Once active, the site answers
`https://yoursite.com/tv/?t=…&id=…&n=…` with Phone TV's share page, with the preview card
(title, picture, a line about it) filled in for whatever is being shared. That is what
Facebook, X and messaging apps read when a link is posted.

Install: zip the `phone-tv-share-cards` folder, then in WordPress go to
Plugins › Add New › Upload Plugin, choose the zip and activate it. There is nothing to set up.

`/tv/about/` shows the plain-language "what is Phone TV?" page, which is kept in
`docs/intro/` with the rest of the site.

It also keeps the iPhone waiting list: the "coming to iPhone" page posts an email address
to `/tv/notify`, and Tools › Phone TV iPhone list shows the count and offers the list as
a CSV. That is its one table (`wp_phonetv_iphone_list`: email and date).

It also keeps people's top 10 scenes. `/tv/scenes/` is the page (kept in `docs/scenes/`):
one list with its vote button (`?l=ID`), every list for a title with the moments picked most
(`?id=tt…`), or the best-liked and newest lists. Phone TV posts to `/tv/scenes/api`
(`publish`, `remove`, `vote`; and `list`, `title`, `recent` to read). Two tables:
`wp_phonetv_lists` (the lists, with a scrambled copy of the device key that posted each)
and `wp_phonetv_votes` (one row per list and scrambled voter key). Tools › Phone TV top 10s
shows the latest lists and can hide one that shouldn't be shown. Posting is limited to 20 an
hour from one address, votes to 120, and one address adds one vote to a list a day. The
whole site takes at most 400 new lists and 4,000 votes an hour and keeps at most 50,000
lists; past those, new lists wait (lists already there can still be changed). Everything
sent is checked before use, every query is prepared, names lose links and markup, and a
request body over 32 KB isn't read. `user` lists everything one person posted, by a public
name that can't be turned back into the key that changes their lists.

If the share page can't be reached it sends visitors on to
the original page on GitHub Pages, so a link never dead-ends.

If the site runs a page cache, exclude `/tv/` from it: every link is its own page.
