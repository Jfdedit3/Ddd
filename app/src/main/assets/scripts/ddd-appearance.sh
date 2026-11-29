#!/bin/bash
set -u
stamp="$HOME/.config/.ddd-breeze6-v2"
backup="$HOME/.config/ddd-before-breeze6"
case "${1:-}" in
prepare)
    [ ! -e "$stamp" ] || exit 0
    mkdir -p "$backup"
    for name in kdeglobals plasmarc plasma-org.kde.plasma.desktop-appletsrc; do
        if [ -f "$HOME/.config/$name" ] && [ ! -e "$backup/$name" ]; then
            cp -p "$HOME/.config/$name" "$backup/$name"
        fi
    done
    if [ ! -e "$backup/.layout-reset" ]; then
        rm -f "$HOME/.config/plasma-org.kde.plasma.desktop-appletsrc"
        for name in Return.desktop; do
            if [ -f "$HOME/Desktop/$name" ]; then mv "$HOME/Desktop/$name" "$backup/$name"; fi
        done
        touch "$backup/.layout-reset"
    fi
    kwriteconfig6 --file kdeglobals --group KDE --key LookAndFeelPackage org.kde.breezedark.desktop
    kwriteconfig6 --file kdeglobals --group KDE --key widgetStyle Breeze
    kwriteconfig6 --file kdeglobals --group KDE --key SingleClick false
    kwriteconfig6 --file kdeglobals --group Icons --key Theme breeze-dark
    kwriteconfig6 --file kdeglobals --group General --key font 'Noto Sans,11,-1,5,50,0,0,0,0,0'
    kwriteconfig6 --file kdeglobals --group General --key menuFont 'Noto Sans,11,-1,5,50,0,0,0,0,0'
    kwriteconfig6 --file plasmarc --group Theme --key name breeze-dark
    kwriteconfig6 --file kcminputrc --group Mouse --key cursorSize 32
    # GUI color tool must run after the X server and session bus start.
    kwriteconfig6 --file kdeglobals --group General --key ColorScheme BreezeDark
    ;;
apply)
    [ ! -e "$stamp" ] || exit 0
    if command -v plasma-apply-colorscheme >/dev/null; then
        timeout 10 plasma-apply-colorscheme BreezeDark || echo "Color scheme tool failed; saved KDE settings retained."
    fi
    # Neutral Ddd wallpaper, independent of the upstream image branding.
    mkdir -p "$HOME/.local/share/ddd"
    cat > "$HOME/.local/share/ddd/wallpaper.svg" <<'SVG'
<svg xmlns="http://www.w3.org/2000/svg" width="1920" height="1080" viewBox="0 0 1920 1080"><defs><linearGradient id="g" x2="1" y2="1"><stop stop-color="#152539"/><stop offset="1" stop-color="#10131b"/></linearGradient></defs><rect width="1920" height="1080" fill="url(#g)"/><path d="M0 1080L1920 300V1080Z" fill="#19374c" opacity=".4"/></svg>
SVG
    taskwidget=org.kde.plasma.taskmanager
    if [ -f /usr/share/plasma/plasmoids/org.kde.plasma.icontasks/contents/ui/main.qml ]; then taskwidget=org.kde.plasma.icontasks; fi
    echo "Task widget: $taskwidget"
    js='var ds=desktops(); for(var i=0;i<ds.length;i++){ds[i].wallpaperPlugin="org.kde.image";ds[i].currentConfigGroup=["Wallpaper","org.kde.image","General"];ds[i].writeConfig("Image","file:///root/.local/share/ddd/wallpaper.svg");} var ps=panels(); if(ps.length===0){var p=new Panel;p.location="bottom";p.addWidget("org.kde.plasma.kickoff");p.addWidget("'$taskwidget'");p.addWidget("org.kde.plasma.systemtray");p.addWidget("org.kde.plasma.digitalclock");ps=panels();} for(var i=0;i<ps.length;i++){if(ps[i].location=="bottom")ps[i].height=48;var ws=ps[i].widgets();for(var j=0;j<ws.length;j++){if(ws[j].type=="org.kde.plasma.icontasks" && "'$taskwidget'"!="org.kde.plasma.icontasks"){ws[j].remove();ps[i].addWidget("'$taskwidget'");}else if(ws[j].type=="org.kde.plasma.kickoff"){ws[j].currentConfigGroup=["General"];ws[j].writeConfig("icon","start-here-kde");ws[j].writeConfig("favorites",["applications:org.kde.dolphin.desktop","applications:org.kde.konsole.desktop","applications:systemsettings.desktop","preferred://browser"]);}}}'
    for attempt in $(seq 1 30); do
        if timeout 3 gdbus call --session --dest org.kde.plasmashell --object-path /PlasmaShell --method org.kde.PlasmaShell.evaluateScript "$js"; then
            touch "$stamp"
            echo "Ddd Breeze appearance applied; panel and wallpaper migration complete"
            exit 0
        fi
        sleep 1
    done
    echo "Ddd appearance not applied; will retry next session"
    exit 1
    ;;
*) exit 2;;
esac
