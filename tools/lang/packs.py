#!/usr/bin/env python3
"""Writes the language packs (res/values-xx/strings.xml) from the table below.

One row per string: its name, then French, Portuguese, Russian, Chinese, Japanese.
A string that isn't here shows in English. To add a langauge, add a column and its code.
"""
import os, html

CODES = ["fr", "pt", "ru", "zh", "ja"]
T = {
"tab_for_you": ["Pour vous", "Para você", "Для вас", "为你推荐", "おすすめ"],
"tab_movies": ["Films", "Filmes", "Фильмы", "电影", "映画"],
"tab_shows": ["Séries", "Séries", "Сериалы", "剧集", "番組"],
"tab_library": ["Bibliothèque", "Biblioteca", "Библиотека", "媒体库", "ライブラリ"],
"tab_apps": ["Applis", "Apps", "Приложения", "应用", "アプリ"],
"tab_discover": ["Découvrir", "Descobrir", "Обзор", "发现", "見つける"],
"tab_channels": ["Chaînes", "Canais", "Каналы", "频道", "チャンネル"],
"row_your_apps": ["Vos applis", "Seus apps", "Ваши приложения", "你的应用", "あなたのアプリ"],
"row_continue": ["Reprendre la lecture", "Continuar assistindo", "Продолжить просмотр", "继续观看", "視聴を続ける"],
"row_library": ["Votre bibliothèque", "Sua biblioteca", "Ваша библиотека", "你的媒体库", "あなたのライブラリ"],
"row_upcoming": ["Nouveaux épisodes pour vous", "Novos episódios para você", "Новые серии для вас", "为你更新的剧集", "あなた向けの新着エピソード"],
"row_saved_people": ["Vos acteurs et studios", "Seus atores e estúdios", "Ваши актёры и студии", "你的演员和制片公司", "あなたの俳優とスタジオ"],
"row_top_picks": ["Sélection pour vous", "Escolhas para você", "Подборка для вас", "为你精选", "あなたへのおすすめ"],
"row_popular_shows": ["Séries populaires", "Séries populares", "Популярные сериалы", "热门剧集", "人気の番組"],
"row_popular_movies": ["Films populaires", "Filmes populares", "Популярные фильмы", "热门电影", "人気の映画"],
"row_top_rated": ["Films les mieux notés", "Filmes mais bem avaliados", "Фильмы с высоким рейтингом", "高分电影", "高評価の映画"],
"row_trending_movies": ["Films tendance", "Filmes em alta", "Фильмы в тренде", "热映电影", "話題の映画"],
"retry": ["Réessayer", "Tentar de novo", "Повторить", "重试", "再試行"],
"cancel": ["Annuler", "Cancelar", "Отмена", "取消", "キャンセル"],
"close": ["Fermer", "Fechar", "Закрыть", "关闭", "閉じる"],
"save": ["Enregistrer", "Salvar", "Сохранить", "保存", "保存"],
"done": ["Terminé", "Concluído", "Готово", "完成", "完了"],
"on": ["Activé", "Ligado", "Вкл.", "开", "オン"],
"off": ["Désactivé", "Desligado", "Выкл.", "关", "オフ"],
"details_trailer": ["Bande-annonce", "Trailer", "Трейлер", "预告片", "予告編"],
"details_cast_heading": ["Distribution", "Elenco", "В ролях", "演员", "キャスト"],
"update_failed_title": ["La mise à jour ne s'est pas installée", "A atualização não foi instalada", "Обновление не установлено", "更新未能安装", "アップデートをインストールできませんでした"],
"settings_check_update": ["Rechercher des mises à jour", "Procurar atualizações", "Проверить обновления", "检查更新", "アップデートを確認"],
"set_group_setup": ["Passer à un autre appareil", "Mudar para outro aparelho", "Перенос на другое устройство", "迁移到其他设备", "別のデバイスへ移す"],
"set_group_updates": ["Mises à jour", "Atualizações", "Обновления", "更新", "アップデート"],
"set_group_help": ["Aide", "Ajuda", "Справка", "帮助", "ヘルプ"],
"set_look": ["Apparence", "Aparência", "Вид", "外观", "外観"],
"set_home": ["Écran d'accueil", "Tela inicial", "Главный экран", "主屏幕", "ホーム画面"],
"set_playback": ["Lecture", "Reprodução", "Воспроизведение", "播放", "再生"],
"set_sources": ["Sources", "Fontes", "Источники", "来源", "ソース"],
"set_system": ["Système", "Sistema", "Система", "系统", "システム"],
"set_addons": ["Extensions", "Complementos", "Дополнения", "插件", "アドオン"],
"player_save_scene": ["Garder la scène", "Salvar cena", "Сохранить сцену", "保存片段", "シーンを保存"],
"player_scenes": ["Scènes", "Cenas", "Сцены", "片段", "シーン"],
"player_lights": ["Lumières", "Luzes", "Свет", "灯光", "照明"],
"player_channels": ["Chaînes", "Canais", "Каналы", "频道", "チャンネル"],
"player_audio": ["Audio", "Áudio", "Звук", "音频", "音声"],
"player_subtitles": ["Sous-titres", "Legendas", "Субтитры", "字幕", "字幕"],
"player_sources": ["Sources", "Fontes", "Источники", "来源", "ソース"],
"player_speed": ["Vitesse", "Velocidade", "Скорость", "速度", "速度"],
"scenes_heading": ["Vos scènes · %1$d", "Suas cenas · %1$d", "Ваши сцены · %1$d", "你的片段 · %1$d", "あなたのシーン · %1$d"],
"library_scenes": ["Scènes · %1$d", "Cenas · %1$d", "Сцены · %1$d", "片段 · %1$d", "シーン · %1$d"],
"scenes_top_make": ["Créer votre top 10", "Criar seu top 10", "Составить свой топ-10", "创建你的前十", "トップ10を作る"],
"scenes_top_open": ["Votre top 10", "Seu top 10", "Ваш топ-10", "你的前十", "あなたのトップ10"],
"scenes_keep_all": ["Garder ces scènes", "Guardar estas cenas", "Сохранить эти сцены", "保存这些片段", "これらのシーンを保存"],
"scenes_top_share_long": ["Partager le top 10", "Compartilhar top 10", "Поделиться топ-10", "分享前十", "トップ10を共有"],
"scenes_all_open": ["Top 10 de tous les temps", "Top 10 de todos os tempos", "Топ-10 за всё время", "历史前十", "オールタイム・トップ10"],
"scenes_browse": ["Les top 10 de tout le monde", "Top 10 de todo mundo", "Топ-10 от всех", "大家的前十", "みんなのトップ10"],
"scenes_open_code": ["Ouvrir un top 10", "Abrir um top 10", "Открыть топ-10", "打开一个前十", "トップ10を開く"],
"live_title": ["TV en direct", "TV ao vivo", "Прямой эфир", "电视直播", "ライブTV"],
"live_add": ["Ajouter une playlist", "Adicionar playlist", "Добавить плейлист", "添加播放列表", "プレイリストを追加"],
"live_search": ["Chercher des chaînes", "Buscar canais", "Поиск каналов", "搜索频道", "チャンネルを検索"],
"live_playlists": ["Playlists", "Playlists", "Плейлисты", "播放列表", "プレイリスト"],
"live_favorites": ["Chaînes favorites", "Canais favoritos", "Избранные каналы", "收藏的频道", "お気に入りチャンネル"],
"live_recent": ["Regardé récemment", "Assistidos recentemente", "Недавно просмотренные", "最近观看", "最近見たもの"],
"live_play": ["Regarder", "Assistir", "Смотреть", "观看", "見る"],
"live_favorite": ["Ajouter aux favoris", "Adicionar aos favoritos", "Добавить в избранное", "加入收藏", "お気に入りに追加"],
"live_unfavorite": ["Retirer des favoris", "Tirar dos favoritos", "Убрать из избранного", "取消收藏", "お気に入りから外す"],
"live_next_channel": ["Chaîne suivante", "Próximo canal", "Следующий канал", "下一个频道", "次のチャンネル"],
"part_movies": ["Films et séries", "Filmes e séries", "Фильмы и сериалы", "电影和剧集", "映画と番組"],
"part_movies_about": ["Le catalogue, vos extensions et services, la bibliothèque, la recherche, Plex, Trakt et vos scènes favorites.", "O catálogo, seus complementos e serviços, biblioteca, busca, Plex, Trakt e cenas favoritas.", "Каталог, ваши дополнения и сервисы, библиотека, поиск, Plex, Trakt и любимые сцены.", "片库、你的插件和服务、媒体库、搜索、Plex、Trakt 和收藏片段。", "カタログ、アドオンとサービス、ライブラリ、検索、Plex、Trakt、お気に入りシーン。"],
"part_live": ["TV en direct", "TV ao vivo", "Прямой эфир", "电视直播", "ライブTV"],
"part_live_about": ["Les chaînes de votre propre playlist IPTV (M3U ou Xtream).", "Canais da sua própria playlist IPTV (M3U ou Xtream).", "Каналы из вашего IPTV-плейлиста (M3U или Xtream).", "来自你自己的 IPTV 播放列表（M3U 或 Xtream）的频道。", "自分のIPTVプレイリスト（M3UまたはXtream）のチャンネル。"],
"part_home": ["Lumières", "Luzes", "Свет", "灯光", "照明"],
"part_home_about": ["Philips Hue ou Home Assistant : la pièce s'assombrit pendant la lecture.", "Philips Hue ou Home Assistant: a sala escurece quando algo é reproduzido.", "Philips Hue или Home Assistant: свет в комнате приглушается во время просмотра.", "Philips Hue 或 Home Assistant：播放时房间灯光变暗。", "Philips HueまたはHome Assistant：再生中は部屋の照明が暗くなります。"],
"part_turn_on": ["Activer %1$s", "Ativar %1$s", "Включить: %1$s", "开启%1$s", "%1$sをオンにする"],
"set_group_parts": ["Ce que fait Phone TV", "O que o Phone TV faz", "Что умеет Phone TV", "Phone TV 的功能", "Phone TVの機能"],
"set_group_language": ["Langue", "Idioma", "Язык", "语言", "言語"],
"set_language": ["Langue", "Idioma", "Язык", "语言", "言語"],
"set_language_hint": ["Ce qui n'est pas encore traduit s'affiche en anglais.", "O que ainda não foi traduzido aparece em inglês.", "Непереведённое показывается на английском.", "尚未翻译的内容以英文显示。", "未翻訳の部分は英語で表示されます。"],
"set_language_device": ["Comme l'appareil", "Igual ao aparelho", "Как на устройстве", "跟随设备", "デバイスと同じ"],
"first_run": ["Guide de configuration", "Guia de configuração", "Мастер настройки", "设置向导", "セットアップガイド"],
"first_run_hint": ["Passez en revue tout ce qu'il y a à connecter, une page à la fois.", "Veja tudo o que há para conectar, uma página por vez.", "Всё, что можно подключить, по одной странице.", "逐页完成所有可连接的内容。", "接続できるものを1ページずつ確認します。"],
"first_step": ["Étape %1$d sur %2$d", "Passo %1$d de %2$d", "Шаг %1$d из %2$d", "第 %1$d 步，共 %2$d 步", "ステップ %1$d / %2$d"],
"first_back": ["Retour", "Voltar", "Назад", "返回", "戻る"],
"first_next": ["Suivant", "Avançar", "Далее", "下一步", "次へ"],
"first_skip": ["Passer", "Pular", "Пропустить", "跳过", "スキップ"],
"first_finish": ["Commencer à regarder", "Começar a assistir", "Начать просмотр", "开始观看", "視聴を始める"],
"first_later": ["Finir plus tard", "Terminar depois", "Закончить позже", "稍后完成", "あとで"],
"first_again": ["Réglages › Système › Guide de configuration rouvre ce guide.", "Ajustes › Sistema › Guia de configuração abre isto de novo.", "Настройки › Система › Мастер настройки — открыть снова.", "设置 › 系统 › 设置向导 可再次打开。", "設定 › システム › セットアップガイド からもう一度開けます。"],
"first_connected": ["Connecté", "Conectado", "Подключено", "已连接", "接続済み"],
"first_parts_title": ["Que voulez-vous que Phone TV fasse ?", "O que você quer que o Phone TV faça?", "Что должен уметь Phone TV?", "你希望 Phone TV 做什么？", "Phone TVで何をしますか？"],
"first_parts_body": ["Phone TV est toujours votre écran d'accueil pour les applis. Cochez ce que vous voulez en plus. Les menus n'affichent que vos choix, modifiables à tout moment dans les Réglages.", "O Phone TV é sempre a sua tela inicial de apps. Marque o que quer além disso. Os menus mostram só o que você escolher, e dá para mudar a qualquer momento nos Ajustes.", "Phone TV — это всегда ваш главный экран с приложениями. Отметьте, что нужно ещё. В меню будет только выбранное; изменить можно в любой момент в Настройках.", "Phone TV 始终是你的应用主屏幕。勾选你还想要的功能。菜单只显示你选择的内容，可随时在设置中更改。", "Phone TVはいつでもアプリのホーム画面です。追加したい機能にチェックを入れてください。メニューには選んだものだけが表示され、設定でいつでも変更できます。"],
"first_bring_title": ["Déjà configuré sur un autre appareil ?", "Já configurou em outro aparelho?", "Уже настроено на другом устройстве?", "已在其他设备上设置过？", "他のデバイスで設定済みですか？"],
"first_bring_body": ["Récupérez tout d'un coup et passez le reste. Seules les parties cochées sont activées ici. Pas d'autre appareil ? Passez cette page.", "Traga tudo de uma vez e pule o resto. Só as partes marcadas ficam ativas aqui. Não tem outro aparelho? Pule esta página.", "Перенесите всё разом и пропустите остальное. Здесь включаются только отмеченные части. Нет другого устройства? Пропустите страницу.", "一次性导入全部设置并跳过其余步骤。这里只会开启你勾选的功能。没有其他设备？跳过此页。", "すべてをまとめて移して、残りをスキップできます。ここではチェックした機能だけがオンになります。他のデバイスがなければスキップしてください。"],
"first_bring_get": ["Depuis une autre TV ou un téléphone avec Phone TV, sur le même Wi-Fi.", "De outra TV ou celular com Phone TV, no mesmo Wi-Fi.", "С другого ТВ или телефона с Phone TV в той же сети Wi-Fi.", "从同一 Wi-Fi 下装有 Phone TV 的电视或手机导入。", "同じWi-Fi上のPhone TV入りのテレビやスマホから。"],
"first_bring_file": ["Depuis un fichier de configuration enregistré.", "De um arquivo de configuração salvo.", "Из сохранённого файла настроек.", "从之前保存的设置文件导入。", "保存しておいた設定ファイルから。"],
"first_bring_phone": ["Collez liens, identifiants et clés depuis le navigateur de votre téléphone au lieu de les taper ici.", "Cole links, logins e chaves pelo navegador do celular em vez de digitar aqui.", "Вставьте ссылки, логины и ключи из браузера телефона вместо ввода пультом.", "用手机浏览器粘贴链接、登录信息和密钥，无需在此输入。", "リンクやログイン情報、キーをスマホのブラウザから貼り付けられます。"],
"first_addons_title": ["Vos extensions", "Seus complementos", "Ваши дополнения", "你的插件", "あなたのアドオン"],
"first_addons_body": ["Les extensions sont la source des films et séries. Phone TV n'en fournit aucune ; utilisez celles que vous avez déjà.", "Os complementos são de onde vêm os filmes e séries. O Phone TV não traz nenhum; use os que você já tem.", "Фильмы и сериалы приходят из дополнений. Своих у Phone TV нет — используйте те, что у вас уже есть.", "电影和剧集来自插件。Phone TV 不自带任何插件，请使用你已有的。", "映画や番組はアドオンから届きます。Phone TVには付属しないので、お持ちのものを使ってください。"],
"first_addons_stremio": ["Connectez-vous une fois et vos extensions Stremio arrivent.", "Entre uma vez e seus complementos do Stremio vêm junto.", "Войдите один раз — и дополнения Stremio перенесутся.", "登录一次即可导入你的 Stremio 插件。", "一度サインインすればStremioのアドオンを取り込めます。"],
"first_addons_link": ["Collez ou tapez le lien d'une extension.", "Cole ou digite o link de um complemento.", "Вставьте или введите ссылку на дополнение.", "粘贴或输入插件链接。", "アドオンのリンクを貼り付けるか入力します。"],
"first_service_title": ["Votre service de téléchargement", "Seu serviço de download", "Ваш сервис загрузки", "你的下载服务", "ダウンロードサービス"],
"first_service_body": ["Si vous payez l'un de ces services, connectez-vous et Phone TV passera par lui. Sinon, les torrents peuvent être lus sur cet appareil. Choisissez, ou passez.", "Se você paga por um destes, entre e o Phone TV reproduz por ele. Sem um, os torrents podem tocar neste aparelho. Escolha um, ou pule.", "Если вы платите за один из этих сервисов, войдите — Phone TV будет играть через него. Без сервиса торренты можно воспроизводить на этом устройстве. Выберите или пропустите.", "如果你订阅了其中一项服务，登录后 Phone TV 将通过它播放。没有的话，可在本设备上播放种子。选择一项，或跳过。", "これらのサービスを契約していればサインインしてください。なければ、このデバイスでトレントを再生できます。選ぶか、スキップしてください。"],
"first_service_sign": ["Connexion avec un code ou votre clé.", "Entre com um código ou sua chave.", "Вход по коду или ключу.", "使用代码或密钥登录。", "コードまたはキーでサインイン。"],
"first_service_torrents": ["Lire les torrents sur cet appareil. Désactivé sauf si vous l'activez.", "Reproduzir torrents neste aparelho. Desligado até você ligar.", "Воспроизводить торренты на этом устройстве. Выключено, пока не включите.", "在本设备上播放种子。默认关闭。", "このデバイスでトレントを再生します。オンにするまでオフです。"],
"first_service_here": ["Torrents sur cet appareil", "Torrents neste aparelho", "Торренты на этом устройстве", "在本设备上播放种子", "このデバイスでトレント"],
"first_trakt_title": ["Trakt", "Trakt", "Trakt", "Trakt", "Trakt"],
"first_trakt_body": ["Trakt garde ce que vous avez vu et vos listes. Connectez-vous et elles apparaissent sur l'écran d'accueil.", "O Trakt guarda o que você assistiu e suas listas. Entre e elas aparecem na tela inicial.", "Trakt хранит историю просмотров и ваши списки. Войдите — и они появятся на главном экране.", "Trakt 保存你的观看记录和列表。登录后它们会显示在主屏幕上。", "Traktは視聴履歴とリストを保存します。サインインするとホーム画面に表示されます。"],
"first_trakt_sign": ["Affiche un code à saisir sur trakt.tv depuis votre téléphone.", "Mostra um código para digitar em trakt.tv no celular.", "Покажет код для ввода на trakt.tv с телефона.", "显示一个代码，在手机上的 trakt.tv 输入。", "スマホでtrakt.tvに入力するコードを表示します。"],
"first_plex_title": ["Plex", "Plex", "Plex", "Plex", "Plex"],
"first_plex_body": ["Vous avez un serveur Plex ? Connectez-le et votre bibliothèque s'affiche avec tout le reste.", "Tem um servidor Plex? Conecte e sua biblioteca fica junto de todo o resto.", "Есть сервер Plex? Подключите его — и ваша библиотека будет рядом со всем остальным.", "有 Plex 服务器？连接后你的媒体库将与其他内容并列显示。", "Plexサーバーをお持ちですか？接続すると自分のライブラリも一緒に並びます。"],
"first_plex_sign": ["Affiche un code à saisir sur plex.tv/link.", "Mostra um código para digitar em plex.tv/link.", "Покажет код для ввода на plex.tv/link.", "显示一个代码，在 plex.tv/link 输入。", "plex.tv/linkに入力するコードを表示します。"],
"first_live_title": ["TV en direct", "TV ao vivo", "Прямой эфир", "电视直播", "ライブTV"],
"first_live_body": ["Ajoutez la playlist de votre fournisseur IPTV : un lien M3U ou un identifiant Xtream. Une grande playlist prend une minute ou deux la première fois, et Phone TV montre où elle en est.", "Adicione a playlist do seu provedor de IPTV: um link M3U ou login Xtream. Uma lista grande leva um ou dois minutos na primeira vez, e o Phone TV mostra o andamento.", "Добавьте плейлист вашего IPTV-провайдера: ссылку M3U или логин Xtream. Большой плейлист в первый раз грузится минуту-две, и Phone TV показывает ход загрузки.", "添加 IPTV 服务商提供的播放列表：M3U 链接或 Xtream 登录信息。大型列表首次加载需要一两分钟，Phone TV 会显示进度。", "IPTVプロバイダーのプレイリスト（M3UリンクまたはXtreamログイン）を追加します。大きなリストは初回に1〜2分かかり、進み具合が表示されます。"],
"first_live_add": ["Lien M3U, identifiant Xtream, ou envoi depuis votre téléphone.", "Link M3U, login Xtream, ou envie pelo celular.", "Ссылка M3U, логин Xtream или отправка с телефона.", "M3U 链接、Xtream 登录，或从手机发送。", "M3Uリンク、Xtreamログイン、またはスマホから送信。"],
"first_lights_title": ["Lumières", "Luzes", "Свет", "灯光", "照明"],
"first_lights_body": ["La pièce peut s'assombrir pendant la lecture, se rallumer un peu en pause, et revenir comme avant à la fin.", "A sala pode escurecer durante a reprodução, clarear um pouco na pausa e voltar ao que era no final.", "Свет может приглушаться во время просмотра, немного включаться на паузе и возвращаться как было в конце.", "播放时房间可以变暗，暂停时稍微调亮，结束后恢复原样。", "再生中は部屋を暗くし、一時停止で少し明るくし、終わると元に戻せます。"],
"first_lights_hue": ["Trouve le pont ; vous appuyez sur son bouton et choisissez la pièce.", "Encontra a ponte; você aperta o botão dela e escolhe o cômodo.", "Найдёт мост; нажмите его кнопку и выберите комнату.", "自动查找桥接器；按下它的按钮并选择房间。", "ブリッジを探します。ボタンを押して部屋を選ぶだけです。"],
"first_lights_ha": ["Collez un jeton depuis votre téléphone, puis choisissez la pièce.", "Cole um token pelo celular e escolha o cômodo.", "Вставьте токен с телефона и выберите комнату.", "从手机粘贴令牌，然后选择房间。", "スマホからトークンを貼り付けて、部屋を選びます。"],
"first_done_title": ["C'est tout", "Isso é tudo", "Вот и всё", "全部完成", "これで完了です"],
"first_done_body": ["Ce que vous avez passé reste dans les Réglages, et Réglages › Système › Ce que fait Phone TV active ou désactive des parties entières.", "O que você pulou está nos Ajustes quando quiser, e Ajustes › Sistema › O que o Phone TV faz liga ou desliga partes inteiras.", "Пропущенное всегда доступно в Настройках, а в «Настройки › Система › Что умеет Phone TV» можно включать и выключать целые части.", "跳过的内容随时可在设置中找到；在 设置 › 系统 › Phone TV 的功能 中可开关整个功能。", "スキップした項目はいつでも設定にあります。設定 › システム › Phone TVの機能 で機能ごとにオン・オフできます。"],
}
PLURALS = {
"first_parts_count": [
    {"one": "Encore %1$d page après celle-ci. On peut la passer.", "other": "Encore %1$d pages après celle-ci. On peut passer chacune."},
    {"one": "Mais %1$d página depois desta. Dá para pular.", "other": "Mais %1$d páginas depois desta. Dá para pular cada uma."},
    {"one": "После этой ещё %1$d страница. Её можно пропустить.", "few": "После этой ещё %1$d страницы. Любую можно пропустить.", "many": "После этой ещё %1$d страниц. Любую можно пропустить.", "other": "После этой ещё %1$d страницы. Любую можно пропустить."},
    {"other": "之后还有 %1$d 页，每一页都可以跳过。"},
    {"other": "このあと %1$d ページあります。どれもスキップできます。"}],
"first_addons_have": [
    {"one": "%1$d extension", "other": "%1$d extensions"}, {"one": "%1$d complemento", "other": "%1$d complementos"},
    {"one": "%1$d дополнение", "few": "%1$d дополнения", "many": "%1$d дополнений", "other": "%1$d дополнения"},
    {"other": "%1$d 个插件"}, {"other": "%1$d 個のアドオン"}],
"first_playlists_have": [
    {"one": "%1$d playlist", "other": "%1$d playlists"}, {"one": "%1$d playlist", "other": "%1$d playlists"},
    {"one": "%1$d плейлист", "few": "%1$d плейлиста", "many": "%1$d плейлистов", "other": "%1$d плейлиста"},
    {"other": "%1$d 个播放列表"}, {"other": "%1$d 件のプレイリスト"}],
"live_channels": [
    {"one": "%1$d chaîne", "other": "%1$d chaînes"}, {"one": "%1$d canal", "other": "%1$d canais"},
    {"one": "%1$d канал", "few": "%1$d канала", "many": "%1$d каналов", "other": "%1$d канала"},
    {"other": "%1$d 个频道"}, {"other": "%1$d チャンネル"}],
}

def esc(s):
    return html.escape(s, quote=False).replace("'", "\\'")

here = os.path.dirname(os.path.abspath(__file__))
res = os.path.join(here, "..", "..", "app", "src", "main", "res")
for i, code in enumerate(CODES):
    out = ['<?xml version="1.0" encoding="utf-8"?>', "<!-- Written by tools/lang/packs.py: change the table there, not this file. -->", "<resources>"]
    for name, row in T.items():
        out.append('    <string name="%s">%s</string>' % (name, esc(row[i])))
    for name, rows in PLURALS.items():
        out.append('    <plurals name="%s">' % name)
        for q, text in rows[i].items():
            out.append('        <item quantity="%s">%s</item>' % (q, esc(text)))
        out.append("    </plurals>")
    out.append("</resources>")
    d = os.path.join(res, "values-" + code)
    os.makedirs(d, exist_ok=True)
    with open(os.path.join(d, "strings.xml"), "w", encoding="utf-8") as f:
        f.write("\n".join(out) + "\n")
    print(code, len(T), "strings")
