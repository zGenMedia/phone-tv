<?php
/**
 * Plugin Name: Phone TV Share Cards
 * Description: Gives every Phone TV share link its own preview card (title, picture, a line about it) on Facebook, X and messaging apps. Serves the share page at /tv/.
 * Version: 1.4.0
 * Author: zGenMedia
 * License: GPL-3.0-or-later
 *
 * Why this exists
 * ---------------
 * Social sites build a link's preview by reading the page's <meta> tags, and they do not
 * run scripts. Phone TV's share page is a static file, so by itself every link would get
 * the same card. This plugin answers yoursite.com/tv/?t=…&id=…&n=… with that same page,
 * after filling in the card for the thing being shared: a film's poster, an actor's face,
 * a studio's logo.
 *
 * /tv/about/ is the plain-language "what is Phone TV?" page. It is written and kept with
 * the rest of Phone TV's site and shown here as is, so editing it never needs this site.
 *
 * It also keeps the iPhone waiting list. Phone TV's "coming to iPhone" page posts an email
 * address to /tv/notify; the address and the date go into one small table, and
 * Tools › Phone TV iPhone list shows how many people are waiting.
 *
 * And it keeps people's top 10 scenes: ten moments from one film, or an all-time ten taken
 * from any films, in the order their owner put them. Phone TV posts a list to /tv/scenes/api
 * when its owner chooses to publish it; /tv/scenes/ shows the lists, lets anyone vote for the ones
 * they like, and adds up which moments in a film people pick most. A list carries a film's
 * public id, ten times, short names for them and the name its owner chose to show. The
 * device that posted it holds a key to change or remove it; only a scrambled form of that
 * key is kept. Votes keep a scrambled form of the voter, so one person counts once.
 * Tools › Phone TV top 10s shows the latest lists and can hide one.
 *
 * Nothing else on the site is touched. Nothing is stored about who shares or opens a link.
 */

if (!defined('ABSPATH')) {
    exit;
}

const PHONETV_SHARE_PATH  = 'tv';
const PHONETV_SHARE_PAGE  = 'https://zgenmedia.github.io/phone-tv/s/index.html';
const PHONETV_ABOUT_PAGE  = 'https://zgenmedia.github.io/phone-tv/intro/index.html';
const PHONETV_SCENES_PAGE = 'https://zgenmedia.github.io/phone-tv/scenes/index.html';
const PHONETV_SHARE_IMAGE = 'https://zgenmedia.github.io/phone-tv/assets/og.jpg';
const PHONETV_LIST_GOAL   = 1000; // how many people asking makes the iPhone version worth building

/** The image hosts a link may point a card at. The app and the page hold the same list. */
function phonetv_share_image_hosts() {
    return array('commons.wikimedia.org', 'upload.wikimedia.org', 'static.tvmaze.com', 'images.metahub.space');
}

// Early, before WordPress goes looking for a post called "tv".
add_action('parse_request', 'phonetv_share_maybe_serve', 1);

function phonetv_share_maybe_serve() {
    $path = trim((string) parse_url(isset($_SERVER['REQUEST_URI']) ? $_SERVER['REQUEST_URI'] : '', PHP_URL_PATH), '/');
    $home = trim((string) parse_url(home_url(), PHP_URL_PATH), '/');
    if ($home !== '' && strpos($path, $home) === 0) {
        $path = trim(substr($path, strlen($home)), '/');
    }
    if ($path === PHONETV_SHARE_PATH . '/notify') {
        phonetv_list_answer();
    }
    if ($path === PHONETV_SHARE_PATH . '/about') {
        phonetv_about_serve();
    }
    if ($path === PHONETV_SHARE_PATH . '/scenes/api') {
        phonetv_scenes_api();
    }
    if ($path === PHONETV_SHARE_PATH . '/scenes') {
        phonetv_scenes_serve();
    }
    if ($path !== PHONETV_SHARE_PATH) {
        return;
    }

    $page = phonetv_fetch_page(PHONETV_SHARE_PAGE, 'phonetv_share_page', 'og:title');
    $query = isset($_SERVER['QUERY_STRING']) ? $_SERVER['QUERY_STRING'] : '';
    if ($page === '') {
        // The page can't be fetched right now: send people to the original, which works without a card.
        wp_redirect('https://zgenmedia.github.io/phone-tv/s/' . ($query !== '' ? '?' . $query : ''), 302);
        exit;
    }

    $subject = phonetv_share_read();
    if ($subject) {
        $card = phonetv_share_describe($subject);
        $here = home_url('/' . PHONETV_SHARE_PATH . '/') . ($query !== '' ? '?' . $query : '');
        $page = phonetv_share_fill($page, $card, $here);
    }

    if (!defined('DONOTCACHEPAGE')) {
        define('DONOTCACHEPAGE', true); // each link is its own page; a page cache would serve one card for all
    }
    status_header(200);
    nocache_headers();
    header('Content-Type: text/html; charset=utf-8');
    header('X-Robots-Tag: noindex');
    echo $page; // phpcs:ignore -- our own page, with every inserted value escaped in phonetv_share_fill()
    exit;
}

/** The "what is Phone TV?" page. The same for everyone, so caches are welcome to keep it for a while. */
function phonetv_about_serve() {
    $page = phonetv_fetch_page(PHONETV_ABOUT_PAGE, 'phonetv_about_page', 'Phone TV');
    if ($page === '') {
        wp_redirect('https://zgenmedia.github.io/phone-tv/', 302);
        exit;
    }
    status_header(200);
    header('Content-Type: text/html; charset=utf-8');
    header('Cache-Control: public, max-age=600');
    echo $page; // phpcs:ignore -- our own page, shown as written
    exit;
}

/**
 * One of Phone TV's pages, fetched from its site and kept for ten minutes.
 * $proof is a piece of text the real page always has, so an error page is never kept or shown.
 */
function phonetv_fetch_page($url, $key, $proof) {
    $cached = get_transient($key);
    if (is_string($cached) && $cached !== '') {
        return $cached;
    }
    $reply = wp_remote_get($url, array('timeout' => 8));
    if (is_wp_error($reply) || wp_remote_retrieve_response_code($reply) !== 200) {
        return '';
    }
    $html = (string) wp_remote_retrieve_body($reply);
    if (strpos($html, $proof) === false) {
        return '';
    }
    set_transient($key, $html, 10 * MINUTE_IN_SECONDS);
    return $html;
}

/**
 * Reads and checks the link. A link names a subject and nothing else: a kind, a public
 * catalog id, a name and, for a person or company, a picture from a known host.
 */
function phonetv_share_read() {
    $get  = wp_unslash($_GET); // phpcs:ignore -- read-only, validated below
    $type = phonetv_field($get, 't');
    $id   = phonetv_field($get, 'id');
    $name = trim(wp_strip_all_tags(phonetv_field($get, 'n')));
    $name = function_exists('mb_substr') ? mb_substr($name, 0, 120) : substr($name, 0, 120);

    if ($type === 'movie' || $type === 'series') {
        $ok = (bool) preg_match('/^tt\d{5,10}$/', $id);
    } elseif ($type === 'company') {
        $ok = preg_match('/^Q\d{1,10}$/', $id) && $name !== '';
    } elseif ($type === 'person') {
        $ok = $id === '' ? $name !== '' : (bool) preg_match('/^Q\d{1,10}$/', $id);
    } else {
        $ok = false;
    }
    if (!$ok) {
        return null;
    }

    $image = '';
    $sent  = phonetv_field($get, 'i');
    $parts = $sent !== '' ? wp_parse_url($sent) : false;
    if ($parts && isset($parts['scheme'], $parts['host']) && $parts['scheme'] === 'https'
        && in_array($parts['host'], phonetv_share_image_hosts(), true)) {
        $image = esc_url_raw($sent, array('https'));
    }

    return array(
        'type'    => $type,
        'id'      => $id,
        'name'    => $name,
        'image'   => $image,
        'network' => isset($get['k']) && $get['k'] === 'network',
    );
}

/** The card for one subject: title, a line about it, and its picture. */
function phonetv_share_describe($s) {
    if ($s['type'] === 'movie' || $s['type'] === 'series') {
        $card = array(
            'title'       => ($s['name'] !== '' ? $s['name'] : 'Something to watch') . ' · on Phone TV',
            'description' => ($s['type'] === 'movie' ? 'Movie' : 'Show') . ' shared from Phone TV, the free TV home screen for phones, TV boxes, PCs and Macs.',
            'image'       => 'https://images.metahub.space/background/medium/' . $s['id'] . '/img',
        );
        // The open catalog's own line about the title makes a better card than ours. Kept for a day.
        $key  = 'phonetv_meta_' . $s['id'];
        $meta = get_transient($key);
        if (!is_array($meta)) {
            $meta  = array();
            $reply = wp_remote_get('https://v3-cinemeta.strem.io/meta/' . $s['type'] . '/' . $s['id'] . '.json', array('timeout' => 5));
            if (!is_wp_error($reply) && wp_remote_retrieve_response_code($reply) === 200) {
                $json = json_decode((string) wp_remote_retrieve_body($reply), true);
                if (isset($json['meta']) && is_array($json['meta'])) {
                    $meta = array(
                        'name' => phonetv_field(isset($json['meta']) ? $json['meta'] : null, 'name'),
                        'year' => phonetv_field(isset($json['meta']) ? $json['meta'] : null, 'releaseInfo'),
                        'text' => phonetv_field(isset($json['meta']) ? $json['meta'] : null, 'description'),
                    );
                    set_transient($key, $meta, DAY_IN_SECONDS);
                }
            }
        }
        if (!empty($meta['name'])) {
            $card['title'] = $meta['name'] . (!empty($meta['year']) ? ' (' . $meta['year'] . ')' : '') . ' · on Phone TV';
        }
        if (!empty($meta['text'])) {
            $card['description'] = wp_html_excerpt($meta['text'], 187, '…');
        }
        return $card;
    }

    $about = $s['type'] === 'person'
        ? 'Everything ' . $s['name'] . ' has been in, in one place.'
        : 'Everything from ' . $s['name'] . ($s['network'] ? ', the network' : '') . ', in one place.';
    return array(
        'title'       => $s['name'] . ' · on Phone TV',
        'description' => $about . ' Shared from Phone TV, the free TV home screen.',
        'image'       => $s['image'] !== '' ? $s['image'] : PHONETV_SHARE_IMAGE,
    );
}

/** Writes the card into the page's tags. Every value is escaped; the page's own markup is left alone. */
function phonetv_share_fill($html, $card, $url) {
    $title = esc_html($card['title']);
    $html  = preg_replace_callback('#<title>.*?</title>#s', function () use ($title) { return '<title>' . $title . '</title>'; }, $html, 1);
    $tags  = array(
        'name="description"'             => $card['description'],
        'property="og:title"'            => $card['title'],
        'property="og:description"'      => $card['description'],
        'property="og:image"'            => $card['image'],
        'property="og:url"'              => $url,
        'name="twitter:title"'           => $card['title'],
        'name="twitter:description"'     => $card['description'],
        'name="twitter:image"'           => $card['image'],
    );
    foreach ($tags as $which => $value) {
        $tag  = '<meta ' . $which . ' content="' . esc_attr($value) . '">';
        $html = preg_replace_callback('#<meta ' . preg_quote($which, '#') . ' content="[^"]*">#', function () use ($tag) { return $tag; }, $html, 1);
    }
    return $html;
}


/* ---------------------------------------------------------------------------------------
 * The iPhone waiting list
 * ------------------------------------------------------------------------------------- */

function phonetv_list_table() {
    global $wpdb;
    return $wpdb->prefix . 'phonetv_iphone_list';
}

/** Makes the table the first time it is needed (replacing the plugin's files doesn't run an install step). */
function phonetv_list_ready() {
    if (get_option('phonetv_list_db') === '1') {
        return;
    }
    global $wpdb;
    require_once ABSPATH . 'wp-admin/includes/upgrade.php';
    dbDelta('CREATE TABLE ' . phonetv_list_table() . " (
        id bigint(20) unsigned NOT NULL AUTO_INCREMENT,
        email varchar(190) NOT NULL,
        joined datetime NOT NULL,
        PRIMARY KEY  (id),
        UNIQUE KEY email (email)
    ) " . $wpdb->get_charset_collate() . ';');
    update_option('phonetv_list_db', '1', false);
}

/** The pages allowed to post to the list: Phone TV's own site, and this one. */
function phonetv_list_origins() {
    $here = wp_parse_url(home_url());
    return array('https://zgenmedia.github.io', $here['scheme'] . '://' . $here['host']);
}

/** Answers /tv/notify: add an address, or take one off. Always replies in JSON and never says whether an address was already there. */
function phonetv_list_answer() {
    $origin = isset($_SERVER['HTTP_ORIGIN']) ? (string) $_SERVER['HTTP_ORIGIN'] : '';
    if (in_array($origin, phonetv_list_origins(), true)) {
        header('Access-Control-Allow-Origin: ' . $origin);
        header('Vary: Origin');
    }
    nocache_headers();
    $method = isset($_SERVER['REQUEST_METHOD']) ? $_SERVER['REQUEST_METHOD'] : 'GET';
    if ($method === 'OPTIONS') {
        header('Access-Control-Allow-Methods: POST');
        status_header(204);
        exit;
    }
    if ($method !== 'POST') {
        wp_send_json(array('ok' => false, 'why' => 'post'), 405);
    }

    $post  = wp_unslash($_POST); // phpcs:ignore -- a public form; everything is validated below
    $email = sanitize_email(trim(phonetv_field($post, 'email')));
    $leave = isset($post['leave']) && $post['leave'] === '1';

    // A field people never see. Whatever fills it in is not a person; it gets a cheerful yes and nothing is kept.
    if (!empty($post['website'])) {
        wp_send_json(array('ok' => true));
    }
    if ($email === '' || !is_email($email) || strlen($email) > 190) {
        wp_send_json(array('ok' => false, 'why' => 'email'), 400);
    }

    // A handful of tries an hour from one address is plenty. Only a scrambled form of it is kept, and only for the hour.
    $who   = 'phonetv_list_' . md5(wp_salt() . (isset($_SERVER['REMOTE_ADDR']) ? $_SERVER['REMOTE_ADDR'] : ''));
    $tries = (int) get_transient($who);
    if ($tries >= 8) {
        wp_send_json(array('ok' => false, 'why' => 'slow'), 429);
    }
    set_transient($who, $tries + 1, HOUR_IN_SECONDS);

    global $wpdb;
    phonetv_list_ready();
    if ($leave) {
        $wpdb->delete(phonetv_list_table(), array('email' => strtolower($email)), array('%s'));
    } else {
        // INSERT IGNORE: signing up twice is not an error and doesn't count twice.
        $wpdb->query($wpdb->prepare(
            'INSERT IGNORE INTO ' . phonetv_list_table() . ' (email, joined) VALUES (%s, %s)',
            strtolower($email),
            current_time('mysql', true)
        ));
    }
    wp_send_json(array('ok' => true));
}

add_action('admin_menu', 'phonetv_list_menu');
add_action('admin_post_phonetv_list_csv', 'phonetv_list_csv');

function phonetv_list_menu() {
    add_management_page('Phone TV iPhone list', 'Phone TV iPhone list', 'manage_options', 'phonetv-iphone-list', 'phonetv_list_screen');
}

/** Tools › Phone TV iPhone list: how many are waiting, the latest few, and the whole list as a file. */
function phonetv_list_screen() {
    if (!current_user_can('manage_options')) {
        return;
    }
    global $wpdb;
    phonetv_list_ready();
    $table  = phonetv_list_table();
    $count  = (int) $wpdb->get_var("SELECT COUNT(*) FROM $table"); // phpcs:ignore -- table name is ours
    $latest = $wpdb->get_results("SELECT email, joined FROM $table ORDER BY id DESC LIMIT 25"); // phpcs:ignore
    $pct    = min(100, (int) round($count * 100 / PHONETV_LIST_GOAL));
    $file   = wp_nonce_url(admin_url('admin-post.php?action=phonetv_list_csv'), 'phonetv_list_csv');

    echo '<div class="wrap"><h1>Phone TV iPhone list</h1>';
    echo '<p style="font-size:15px">People who asked to hear when Phone TV comes to iPhone.</p>';
    echo '<p style="font-size:40px;font-weight:700;margin:18px 0 6px">' . esc_html(number_format_i18n($count))
        . ' <span style="font-size:15px;font-weight:400;color:#646970">of ' . esc_html(number_format_i18n(PHONETV_LIST_GOAL)) . '</span></p>';
    echo '<div style="max-width:420px;height:10px;background:#dcdcde;border-radius:5px;overflow:hidden"><div style="height:10px;width:'
        . esc_attr($pct) . '%;background:' . ($count >= PHONETV_LIST_GOAL ? '#00a32a' : '#2271b1') . '"></div></div>';
    if ($count >= PHONETV_LIST_GOAL) {
        echo '<p><strong>The goal has been reached.</strong></p>';
    }
    echo '<p style="margin-top:18px"><a class="button button-primary" href="' . esc_url($file) . '">Download the list (CSV)</a></p>';
    if ($latest) {
        echo '<h2>Latest</h2><table class="widefat striped" style="max-width:560px"><thead><tr><th>Email</th><th>Joined (UTC)</th></tr></thead><tbody>';
        foreach ($latest as $row) {
            echo '<tr><td>' . esc_html($row->email) . '</td><td>' . esc_html($row->joined) . '</td></tr>';
        }
        echo '</tbody></table>';
    }
    echo '</div>';
}

function phonetv_list_csv() {
    if (!current_user_can('manage_options')) {
        wp_die('Not allowed.');
    }
    check_admin_referer('phonetv_list_csv');
    global $wpdb;
    phonetv_list_ready();
    $rows = $wpdb->get_results('SELECT email, joined FROM ' . phonetv_list_table() . ' ORDER BY id', ARRAY_N); // phpcs:ignore
    nocache_headers();
    header('Content-Type: text/csv; charset=utf-8');
    header('Content-Disposition: attachment; filename="phone-tv-iphone-list.csv"');
    $out = fopen('php://output', 'w');
    fputcsv($out, array('email', 'joined_utc'));
    foreach ($rows as $row) {
        // An address can't start a spreadsheet formula, but be safe with anything that slipped through.
        $row[0] = ltrim($row[0], "=+-@\t\r");
        fputcsv($out, $row);
    }
    fclose($out);
    exit;
}


/* ---------------------------------------------------------------------------------------
 * Top 10 scenes
 * ------------------------------------------------------------------------------------- */

const PHONETV_SCENES_PER_LIST = 10;
/** The most lists the site keeps. Past it, new lists wait (lists already there can still be changed): a flood can't fill the database. */
const PHONETV_SCENES_MAX_LISTS = 50000;
/** New lists, and votes, the whole site takes in an hour, from everyone together. */
const PHONETV_SCENES_NEW_PER_HOUR   = 400;
const PHONETV_SCENES_VOTES_PER_HOUR = 4000;
/** Bumped when the tables change, so the change is made once. */
const PHONETV_SCENES_DB = '2';

function phonetv_scenes_tables() {
    global $wpdb;
    return array($wpdb->prefix . 'phonetv_lists', $wpdb->prefix . 'phonetv_votes');
}

/** Makes the two tables the first time they are needed. */
function phonetv_scenes_ready() {
    if (get_option('phonetv_scenes_db') === PHONETV_SCENES_DB) {
        return;
    }
    global $wpdb;
    list($lists, $votes) = phonetv_scenes_tables();
    require_once ABSPATH . 'wp-admin/includes/upgrade.php';
    $charset = $wpdb->get_charset_collate();
    dbDelta("CREATE TABLE $lists (
        id varchar(12) NOT NULL,
        title_id varchar(16) NOT NULL,
        kind varchar(8) NOT NULL,
        title varchar(160) NOT NULL,
        year varchar(12) NOT NULL DEFAULT '',
        scenes text NOT NULL,
        by_name varchar(40) NOT NULL DEFAULT '',
        owner char(64) NOT NULL,
        who char(12) NOT NULL DEFAULT '',
        votes int(11) NOT NULL DEFAULT 0,
        hidden tinyint(1) NOT NULL DEFAULT 0,
        made datetime NOT NULL,
        changed datetime NOT NULL,
        PRIMARY KEY  (id),
        UNIQUE KEY owner_title (owner,title_id),
        KEY title_id (title_id),
        KEY votes (votes),
        KEY made (made),
        KEY who (who)
    ) $charset;");
    dbDelta("CREATE TABLE $votes (
        list_id varchar(12) NOT NULL,
        voter char(64) NOT NULL,
        made datetime NOT NULL,
        PRIMARY KEY  (list_id,voter)
    ) $charset;");
    // Lists posted before "who" existed get theirs, worked out the same way phonetv_public() does.
    foreach ((array) $wpdb->get_col("SELECT DISTINCT owner FROM $lists WHERE who = ''") as $owner) { // phpcs:ignore -- table name is ours
        $wpdb->update($lists, array('who' => phonetv_public($owner)), array('owner' => $owner));
    }
    update_option('phonetv_scenes_db', PHONETV_SCENES_DB, false);
}

/**
 * The public name for whoever posted a list: the same for all their lists, so "more from
 * this person" can be shown, but it can't be turned back into the key that changes them.
 */
function phonetv_public($owner_hash) {
    return substr(hash('sha256', wp_salt('auth') . '|public|' . $owner_hash), 0, 12);
}

/** Counts a try against an hourly allowance for the whole site. False once it is used up. */
function phonetv_site_allowance($what, $per_hour) {
    $key   = 'phonetv_site_' . $what . '_' . gmdate('YmdH');
    $tries = (int) get_transient($key);
    if ($tries >= $per_hour) {
        return false;
    }
    set_transient($key, $tries + 1, HOUR_IN_SECONDS + 300);
    return true;
}

/** A key, an address or a browser's token, scrambled with this site's secret so it can be compared but not read back. */
function phonetv_scramble($what) {
    return hash('sha256', wp_salt('auth') . '|' . $what);
}

function phonetv_client_ip() {
    return isset($_SERVER['REMOTE_ADDR']) ? (string) $_SERVER['REMOTE_ADDR'] : '';
}

/** Counts a try against an hourly allowance for one address. False once it is used up. */
function phonetv_allowance($what, $per_hour) {
    $key   = 'phonetv_' . $what . '_' . md5(wp_salt() . phonetv_client_ip());
    $tries = (int) get_transient($key);
    if ($tries >= $per_hour) {
        return false;
    }
    set_transient($key, $tries + 1, HOUR_IN_SECONDS);
    return true;
}

/** A field from a request as text: empty for anything that isn't plain text or a number. */
function phonetv_field($from, $key) {
    if (!is_array($from) || !isset($from[$key])) {
        return '';
    }
    $v = $from[$key];
    return is_string($v) || is_int($v) || is_float($v) ? (string) $v : '';
}

/**
 * Words people chose (a list's name for a scene, the name shown with it): cut to length, with
 * links and anything that only looks like markup taken out, so a list can't be used to
 * advertise or to put a link on zgenmedia.com.
 */
function phonetv_words($text, $length) {
    $text = phonetv_clip($text, 400);
    $text = preg_replace('~\b(?:https?://|www\.)\S*~iu', '', $text);
    $text = preg_replace('~\b[\w-]+(?:\.[\w-]+)*\.(?:com|net|org|io|xyz|ru|cn|tk|top|info|biz|me|co|tv|ly|gg|link|click|site|online)\b\S*~iu', '', $text);
    $text = str_replace(array('<', '>', '{', '}', '`'), '', $text);
    return phonetv_clip($text, $length);
}

function phonetv_clip($text, $length) {
    $text = trim(preg_replace('/\s+/u', ' ', wp_strip_all_tags((string) $text)));
    return function_exists('mb_substr') ? mb_substr($text, 0, $length) : substr($text, 0, $length);
}

/** The page: one list, a film's lists, or the newest and best-liked. The card is filled for a list. */
function phonetv_scenes_serve() {
    $page = phonetv_fetch_page(PHONETV_SCENES_PAGE, 'phonetv_scenes_page', 'phonetv-scenes');
    if ($page === '') {
        wp_redirect('https://zgenmedia.github.io/phone-tv/', 302);
        exit;
    }
    $get = wp_unslash($_GET); // phpcs:ignore -- read-only, validated below
    $list = phonetv_scenes_get(phonetv_field($get, 'l'));
    if ($list) {
        $who   = $list['by'] !== '' ? $list['by'] . "'s" : 'A';
        $first = $list['scenes'][0];
        $mixed = $list['title_id'] === 'all';
        $card  = array(
            'title'       => $who . ($mixed ? ' top 10 movie scenes' : ' top 10 scenes in ' . $list['title']) . ' · on Phone TV',
            'description' => 'Number one: ' . ($mixed ? $first['n'] . ', ' : '') . phonetv_scene_line($first) . '. See all ten, vote for the best list, and make your own.',
            'image'       => 'https://images.metahub.space/background/medium/' . ($mixed ? $first['t'] : $list['title_id']) . '/img',
        );
        $here = home_url('/' . PHONETV_SHARE_PATH . '/scenes/') . '?l=' . rawurlencode($list['id']);
        $page = phonetv_share_fill($page, $card, $here);
    }
    if (!defined('DONOTCACHEPAGE')) {
        define('DONOTCACHEPAGE', true);
    }
    status_header(200);
    nocache_headers();
    header('Content-Type: text/html; charset=utf-8');
    echo $page; // phpcs:ignore -- our own page, every inserted value escaped
    exit;
}

function phonetv_scene_line($scene) {
    $at  = (int) $scene['at'];
    $clk = $at >= 3600 ? sprintf('%d:%02d:%02d', $at / 3600, $at / 60 % 60, $at % 60) : sprintf('%d:%02d', $at / 60, $at % 60);
    $ep  = !empty($scene['s']) ? sprintf('S%d · E%d ', $scene['s'], $scene['e']) : '';
    return $ep . $clk . ($scene['name'] !== '' ? ' ' . $scene['name'] : '');
}

/** One list as the page and the app read it; null for none, or one that has been hidden. */
function phonetv_scenes_get($id) {
    if (!preg_match('/^[a-z0-9]{6,12}$/', $id)) {
        return null;
    }
    global $wpdb;
    phonetv_scenes_ready();
    list($lists) = phonetv_scenes_tables();
    $row = $wpdb->get_row($wpdb->prepare("SELECT * FROM $lists WHERE id = %s AND hidden = 0", $id), ARRAY_A); // phpcs:ignore -- table name is ours
    return $row ? phonetv_scenes_shape($row) : null;
}

function phonetv_scenes_shape($row) {
    $scenes = json_decode($row['scenes'], true);
    return array(
        'id'       => $row['id'],
        'kind'     => $row['kind'],
        'title_id' => $row['title_id'],
        'title'    => $row['title'],
        'year'     => $row['year'],
        'by'       => $row['by_name'],
        'who'      => isset($row['who']) ? $row['who'] : '',
        'votes'    => (int) $row['votes'],
        'made'     => $row['made'],
        'scenes'   => is_array($scenes) ? $scenes : array(),
    );
}

/**
 * /tv/scenes/api?do=…
 *   publish (POST, from Phone TV): a top 10, or a new version of the one this device posted for that film
 *   remove  (POST): the device that posted a list takes it down
 *   vote    (POST): one vote per person per list; voting again takes it back
 *   list, title, recent, user (GET): what the page and the app show
 *
 * Everything sent is checked before it is used: ids must look like ids, numbers like
 * numbers, words are cut short and lose links and markup. Every query is prepared. One
 * address can post 20 lists and cast 120 votes an hour, and adds one vote to a list a day;
 * the whole site takes at most 400 new lists and 4000 votes an hour, and keeps at most
 * 50,000 lists. Nothing here signs anyone in or touches the rest of the site.
 */
function phonetv_scenes_api() {
    $origin = isset($_SERVER['HTTP_ORIGIN']) ? (string) $_SERVER['HTTP_ORIGIN'] : '';
    if (in_array($origin, phonetv_list_origins(), true)) {
        header('Access-Control-Allow-Origin: ' . $origin);
        header('Vary: Origin');
    }
    nocache_headers();
    $method = isset($_SERVER['REQUEST_METHOD']) ? $_SERVER['REQUEST_METHOD'] : 'GET';
    if ($method === 'OPTIONS') {
        header('Access-Control-Allow-Methods: GET, POST');
        header('Access-Control-Allow-Headers: Content-Type');
        status_header(204);
        exit;
    }
    $get  = wp_unslash($_GET); // phpcs:ignore -- validated per action
    $do   = phonetv_field($get, 'do');
    $body = array();
    if ($method === 'POST') {
        // A list is a few kilobytes; anything much bigger isn't one, and isn't read.
        $raw = file_get_contents('php://input', false, null, 0, 32768 + 1);
        if (is_string($raw) && strlen($raw) > 32768) {
            wp_send_json(array('ok' => false, 'why' => 'size'), 413);
        }
        $body = json_decode(is_string($raw) ? $raw : '', true, 8);
        if (!is_array($body)) {
            $body = wp_unslash($_POST); // phpcs:ignore -- a form post from the page, validated below
        }
    }
    phonetv_scenes_ready();
    switch ($do) {
        case 'publish': $method === 'POST' ? phonetv_scenes_publish($body) : wp_send_json(array('ok' => false, 'why' => 'post'), 405); break;
        case 'remove':  $method === 'POST' ? phonetv_scenes_remove($body) : wp_send_json(array('ok' => false, 'why' => 'post'), 405); break;
        case 'vote':    $method === 'POST' ? phonetv_scenes_vote($body) : wp_send_json(array('ok' => false, 'why' => 'post'), 405); break;
        case 'list':    phonetv_scenes_one($get); break;
        case 'title':   phonetv_scenes_for_title($get); break;
        case 'recent':  phonetv_scenes_recent(); break;
        case 'user':    phonetv_scenes_user($get); break;
        default:        wp_send_json(array('ok' => false, 'why' => 'do'), 400);
    }
    exit;
}

function phonetv_scenes_publish($in) {
    $kind  = phonetv_field($in, 't');
    $id    = phonetv_field($in, 'id');
    $owner = phonetv_field($in, 'owner');
    $given = isset($in['scenes']) && is_array($in['scenes']) ? $in['scenes'] : array();
    // One film's ten ("movie"/"series" and its id), or an all-time ten from any films ("mixed", id "all").
    $mixed = $kind === 'mixed' && $id === 'all';
    if ((!$mixed && (($kind !== 'movie' && $kind !== 'series') || !preg_match('/^tt\d{5,10}$/', $id)))
        || !preg_match('/^[a-f0-9]{32,64}$/', $owner) || count($given) !== PHONETV_SCENES_PER_LIST) {
        wp_send_json(array('ok' => false, 'why' => 'list'), 400);
    }
    $scenes = array();
    foreach ($given as $one) {
        if (!is_array($one)) {
            wp_send_json(array('ok' => false, 'why' => 'list'), 400);
        }
        $at = isset($one['at']) && is_numeric($one['at']) ? (int) $one['at'] : -1;
        $se = isset($one['s']) && is_numeric($one['s']) ? (int) $one['s'] : 0;
        $ep = isset($one['e']) && is_numeric($one['e']) ? (int) $one['e'] : 0;
        if ($at < 0 || $at > 36000 || $se < 0 || $se > 999 || $ep < 0 || $ep > 9999) {
            wp_send_json(array('ok' => false, 'why' => 'list'), 400);
        }
        $scene = array('at' => $at, 's' => $se, 'e' => $ep, 'name' => phonetv_words(phonetv_field($one, 'name'), 60));
        if ($mixed) {
            $film = phonetv_field($one, 't');
            if (!preg_match('/^tt\d{5,10}$/', $film)) {
                wp_send_json(array('ok' => false, 'why' => 'list'), 400);
            }
            $scene['t'] = $film;
            $scene['n'] = phonetv_words(phonetv_field($one, 'n'), 160);
            $scene['k'] = isset($one['k']) && $one['k'] === 'series' ? 'series' : 'movie';
        }
        $scenes[] = $scene;
    }
    if (!phonetv_allowance('publish', 20)) {
        wp_send_json(array('ok' => false, 'why' => 'slow'), 429);
    }
    global $wpdb;
    list($lists) = phonetv_scenes_tables();
    $mine  = phonetv_scramble('owner|' . $owner);
    $now   = current_time('mysql', true);
    $title = $mixed ? 'All-time top 10' : phonetv_words(phonetv_field($in, 'n'), 160);
    $year  = phonetv_clip(phonetv_field($in, 'y'), 12);
    $by    = phonetv_words(phonetv_field($in, 'by'), 30);
    $had   = $wpdb->get_var($wpdb->prepare("SELECT id FROM $lists WHERE owner = %s AND title_id = %s", $mine, $id)); // phpcs:ignore
    if ($had) {
        $wpdb->update($lists, array('scenes' => wp_json_encode($scenes), 'title' => $title !== '' ? $title : $id, 'year' => $year,
            'by_name' => $by, 'who' => phonetv_public($mine), 'changed' => $now), array('id' => $had));
        $list = $had;
    } else {
        // A new list counts against the site's hour and its total, as well as the address's hour.
        if ((int) $wpdb->get_var("SELECT COUNT(*) FROM $lists") >= PHONETV_SCENES_MAX_LISTS || !phonetv_site_allowance('lists', PHONETV_SCENES_NEW_PER_HOUR)) { // phpcs:ignore
            wp_send_json(array('ok' => false, 'why' => 'busy'), 503);
        }
        do {
            $list = strtolower(wp_generate_password(8, false, false));
        } while ($wpdb->get_var($wpdb->prepare("SELECT id FROM $lists WHERE id = %s", $list))); // phpcs:ignore
        $wpdb->insert($lists, array('id' => $list, 'title_id' => $id, 'kind' => $kind, 'title' => $title !== '' ? $title : $id,
            'year' => $year, 'scenes' => wp_json_encode($scenes), 'by_name' => $by, 'owner' => $mine, 'who' => phonetv_public($mine), 'votes' => 0,
            'hidden' => 0, 'made' => $now, 'changed' => $now));
        delete_transient('phonetv_scenes_recent');
    }
    wp_send_json(array('ok' => true, 'list' => $list, 'url' => home_url('/' . PHONETV_SHARE_PATH . '/scenes/') . '?l=' . $list));
}

function phonetv_scenes_remove($in) {
    $list  = phonetv_field($in, 'l');
    $owner = phonetv_field($in, 'owner');
    if (!preg_match('/^[a-z0-9]{6,12}$/', $list) || !preg_match('/^[a-f0-9]{32,64}$/', $owner)) {
        wp_send_json(array('ok' => false, 'why' => 'list'), 400);
    }
    global $wpdb;
    list($lists, $votes) = phonetv_scenes_tables();
    $gone = $wpdb->delete($lists, array('id' => $list, 'owner' => phonetv_scramble('owner|' . $owner)));
    if ($gone) {
        $wpdb->delete($votes, array('list_id' => $list));
        delete_transient('phonetv_scenes_recent');
    }
    wp_send_json(array('ok' => (bool) $gone));
}

/** One vote for a list. The same person voting again takes their vote back. */
function phonetv_scenes_vote($in) {
    $list  = phonetv_field($in, 'l');
    $voter = phonetv_field($in, 'voter');
    if (!preg_match('/^[a-z0-9]{6,12}$/', $list) || !preg_match('/^[a-zA-Z0-9]{16,64}$/', $voter) || !phonetv_scenes_get($list)) {
        wp_send_json(array('ok' => false, 'why' => 'list'), 400);
    }
    if (!empty($in['website'])) {
        wp_send_json(array('ok' => true)); // filled in by something that isn't a person
    }
    if (!phonetv_allowance('vote', 120)) {
        wp_send_json(array('ok' => false, 'why' => 'slow'), 429);
    }
    global $wpdb;
    list($lists, $votes) = phonetv_scenes_tables();
    $who = phonetv_scramble('voter|' . $voter);
    $had = $wpdb->get_var($wpdb->prepare("SELECT 1 FROM $votes WHERE list_id = %s AND voter = %s", $list, $who)); // phpcs:ignore
    // One address adds one vote to a list a day, however many browsers or tokens it uses: a list can't be voted up from one place.
    $from = 'phonetv_voted_' . md5(wp_salt() . phonetv_client_ip() . '|' . $list);
    if (!$had && (get_transient($from) || !phonetv_site_allowance('votes', PHONETV_SCENES_VOTES_PER_HOUR))) {
        $count = (int) $wpdb->get_var($wpdb->prepare("SELECT votes FROM $lists WHERE id = %s", $list)); // phpcs:ignore
        wp_send_json(array('ok' => true, 'votes' => $count, 'voted' => false, 'why' => 'once'));
    }
    if ($had) {
        $wpdb->delete($votes, array('list_id' => $list, 'voter' => $who));
        delete_transient($from);
    } else {
        set_transient($from, 1, DAY_IN_SECONDS);
        $wpdb->query($wpdb->prepare("INSERT IGNORE INTO $votes (list_id, voter, made) VALUES (%s, %s, %s)", $list, $who, current_time('mysql', true))); // phpcs:ignore
    }
    $count = (int) $wpdb->get_var($wpdb->prepare("SELECT COUNT(*) FROM $votes WHERE list_id = %s", $list)); // phpcs:ignore
    $wpdb->update($lists, array('votes' => $count), array('id' => $list));
    wp_send_json(array('ok' => true, 'votes' => $count, 'voted' => !$had));
}

function phonetv_scenes_voted($list, $get) {
    $voter = phonetv_field($get, 'voter');
    if (!preg_match('/^[a-zA-Z0-9]{16,64}$/', $voter)) {
        return false;
    }
    global $wpdb;
    list(, $votes) = phonetv_scenes_tables();
    return (bool) $wpdb->get_var($wpdb->prepare("SELECT 1 FROM $votes WHERE list_id = %s AND voter = %s", $list, phonetv_scramble('voter|' . $voter))); // phpcs:ignore
}

function phonetv_scenes_one($get) {
    $list = phonetv_scenes_get(phonetv_field($get, 'l'));
    if (!$list) {
        wp_send_json(array('ok' => false, 'why' => 'gone'), 404);
    }
    $list['voted'] = phonetv_scenes_voted($list['id'], $get);
    wp_send_json(array('ok' => true, 'list' => $list));
}

/**
 * Every list for one film, best-liked first, and the moments people pick most: each scene
 * scores by its place in its list (eleven less its rank), and scenes within half a minute of
 * each other in the same episode are the same moment.
 */
function phonetv_scenes_for_title($get) {
    $id = phonetv_field($get, 'id');
    if (!preg_match('/^tt\d{5,10}$/', $id) && $id !== 'all') {
        wp_send_json(array('ok' => false, 'why' => 'id'), 400);
    }
    global $wpdb;
    list($lists) = phonetv_scenes_tables();
    $rows = $wpdb->get_results($wpdb->prepare("SELECT * FROM $lists WHERE title_id = %s AND hidden = 0 ORDER BY votes DESC, made DESC LIMIT 60", $id), ARRAY_A); // phpcs:ignore
    $out = array();
    $moments = array();
    foreach ($rows as $row) {
        $list = phonetv_scenes_shape($row);
        $list['voted'] = phonetv_scenes_voted($list['id'], $get);
        $out[] = $list;
        foreach ($list['scenes'] as $rank => $scene) {
            $placed = false;
            foreach ($moments as &$m) {
                if ($m['s'] === $scene['s'] && $m['e'] === $scene['e'] && abs($m['at'] - $scene['at']) <= 30) {
                    $m['points'] += PHONETV_SCENES_PER_LIST - $rank;
                    $m['lists']  += 1;
                    if ($m['name'] === '' && $scene['name'] !== '') {
                        $m['name'] = $scene['name'];
                    }
                    $placed = true;
                    break;
                }
            }
            unset($m);
            if (!$placed) {
                $moments[] = array('at' => (int) $scene['at'], 's' => (int) $scene['s'], 'e' => (int) $scene['e'],
                    'name' => $scene['name'], 'points' => PHONETV_SCENES_PER_LIST - $rank, 'lists' => 1);
            }
        }
    }
    usort($moments, function ($a, $b) { return $b['points'] - $a['points']; });
    // Across all-time lists the same time means nothing: moments are only added up within one film.
    wp_send_json(array('ok' => true, 'lists' => $out, 'moments' => count($out) > 1 && $id !== 'all' ? array_slice($moments, 0, 10) : array()));
}

/** The newest and best-liked lists. Worked out once a minute at most, however many people open the page. */
function phonetv_scenes_recent() {
    $kept = get_transient('phonetv_scenes_recent');
    if (is_array($kept)) {
        wp_send_json($kept);
    }
    global $wpdb;
    list($lists) = phonetv_scenes_tables();
    $newest = $wpdb->get_results("SELECT * FROM $lists WHERE hidden = 0 ORDER BY made DESC LIMIT 24", ARRAY_A); // phpcs:ignore
    $liked  = $wpdb->get_results("SELECT * FROM $lists WHERE hidden = 0 AND votes > 0 ORDER BY votes DESC, made DESC LIMIT 24", ARRAY_A); // phpcs:ignore
    $answer = array('ok' => true, 'newest' => array_map('phonetv_scenes_shape', $newest), 'liked' => array_map('phonetv_scenes_shape', $liked));
    set_transient('phonetv_scenes_recent', $answer, MINUTE_IN_SECONDS);
    wp_send_json($answer);
}

/** Every list one person posted (by their public name): their film top 10s and their all-time one. */
function phonetv_scenes_user($get) {
    $who = phonetv_field($get, 'u');
    if (!preg_match('/^[a-f0-9]{12}$/', $who)) {
        wp_send_json(array('ok' => false, 'why' => 'u'), 400);
    }
    global $wpdb;
    list($lists) = phonetv_scenes_tables();
    $rows = $wpdb->get_results($wpdb->prepare("SELECT * FROM $lists WHERE who = %s AND hidden = 0 ORDER BY title_id = 'all' DESC, changed DESC LIMIT 100", $who), ARRAY_A); // phpcs:ignore
    $out = array();
    foreach ($rows as $row) {
        $list = phonetv_scenes_shape($row);
        $list['voted'] = phonetv_scenes_voted($list['id'], $get);
        $out[] = $list;
    }
    wp_send_json(array('ok' => true, 'lists' => $out));
}

add_action('admin_menu', 'phonetv_scenes_menu');
add_action('admin_post_phonetv_scenes_hide', 'phonetv_scenes_hide');

function phonetv_scenes_menu() {
    add_management_page('Phone TV top 10s', 'Phone TV top 10s', 'manage_options', 'phonetv-top10s', 'phonetv_scenes_screen');
}

/** Tools › Phone TV top 10s: the latest lists, with a way to hide one that shouldn't be shown. */
function phonetv_scenes_screen() {
    if (!current_user_can('manage_options')) {
        return;
    }
    global $wpdb;
    phonetv_scenes_ready();
    list($lists) = phonetv_scenes_tables();
    $count = (int) $wpdb->get_var("SELECT COUNT(*) FROM $lists"); // phpcs:ignore
    $votes = (int) $wpdb->get_var("SELECT COALESCE(SUM(votes),0) FROM $lists"); // phpcs:ignore
    $rows  = $wpdb->get_results("SELECT * FROM $lists ORDER BY made DESC LIMIT 60", ARRAY_A); // phpcs:ignore
    echo '<div class="wrap"><h1>Phone TV top 10s</h1>';
    echo '<p style="font-size:15px">' . esc_html(number_format_i18n($count)) . ' lists, ' . esc_html(number_format_i18n($votes)) . ' votes. '
        . 'A hidden list stays in place for its owner but is not shown or counted anywhere.</p>';
    if ($rows) {
        echo '<table class="widefat striped"><thead><tr><th>Film</th><th>By</th><th>Number one</th><th>Votes</th><th>Posted (UTC)</th><th></th></tr></thead><tbody>';
        foreach ($rows as $row) {
            $list = phonetv_scenes_shape($row);
            $view = home_url('/' . PHONETV_SHARE_PATH . '/scenes/') . '?l=' . $list['id'];
            $flip = wp_nonce_url(admin_url('admin-post.php?action=phonetv_scenes_hide&l=' . $list['id']), 'phonetv_scenes_hide_' . $list['id']);
            echo '<tr' . ($row['hidden'] ? ' style="opacity:.5"' : '') . '><td><a href="' . esc_url($view) . '" target="_blank">' . esc_html($list['title']) . '</a></td>'
                . '<td>' . esc_html($list['by']) . '</td><td>' . esc_html(isset($list['scenes'][0]) ? phonetv_scene_line($list['scenes'][0]) : '') . '</td>'
                . '<td>' . esc_html((string) $list['votes']) . '</td><td>' . esc_html($list['made']) . '</td>'
                . '<td><a class="button" href="' . esc_url($flip) . '">' . ($row['hidden'] ? 'Show' : 'Hide') . '</a></td></tr>';
        }
        echo '</tbody></table>';
    }
    echo '</div>';
}

function phonetv_scenes_hide() {
    $list = isset($_GET['l']) ? sanitize_key(wp_unslash($_GET['l'])) : '';
    if (!current_user_can('manage_options')) {
        wp_die('Not allowed.');
    }
    check_admin_referer('phonetv_scenes_hide_' . $list);
    global $wpdb;
    list($lists) = phonetv_scenes_tables();
    $wpdb->query($wpdb->prepare("UPDATE $lists SET hidden = 1 - hidden WHERE id = %s", $list)); // phpcs:ignore
    delete_transient('phonetv_scenes_recent');
    wp_safe_redirect(admin_url('tools.php?page=phonetv-top10s'));
    exit;
}
