# WL Client

1. Скачайте `libv2ray.aar` из Releases репозитория github.com/2dust/AndroidLibXrayLite и положите в `app/libs/`.
2. Положите `geoip.dat` и `geosite.dat` (релизы v2fly/geoip и v2fly/domain-list-community; второй файл там называется `dlc.dat`, переименуйте) в `app/src/main/assets/`.
3. Откройте папку в Android Studio (JDK 17), дождитесь синхронизации и нажмите Run.
4. В приложении импортируйте JSON, выберите сервер или «Авто», нажмите «Подключить».

Не коммитьте свой JSON в репозиторий: в нём ключи доступа.

Импортируются JSON-конфиг Xray и списки ссылок (vmess, vless, trojan, ss, hysteria2), в том числе подписки в base64. Ссылки с плагинами, obfs и неподдерживаемыми транспортами пропускаются.
Также: Xray JSON (один конфиг или массив профилей), sing-box JSON, Clash YAML, URL подписки, ссылки hiddify://import, happ://add, v2rayng://install-config. Не поддерживаются: happ://crypt, TUIC, WireGuard.

0.2: пинг (TCP) с сортировкой, обновление подписки, приложения мимо VPN, журнал, счётчик трафика.
