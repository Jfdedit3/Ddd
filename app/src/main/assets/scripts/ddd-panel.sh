#!/bin/bash
set -eu
stamp="$HOME/.config/.ddd-panel-v3"
[ ! -e "$stamp" ] || exit 0
mkdir -p "$HOME/.config/ddd-before-panel-v3"
for name in plasma-org.kde.plasma.desktop-appletsrc plasmashellrc; do
    if [ -f "$HOME/.config/$name" ]; then
        cp -n "$HOME/.config/$name" "$HOME/.config/ddd-before-panel-v3/$name" || true
    fi
done
# Preserve all existing widgets and their settings. Move them using the official
# Plasma 6 scripting API, rather than reconstructing the entire panel.
js=$(cat <<'JS'
var ps=panels();
var found=0;
for (var i=0;i<ps.length;i++) {
    var p=ps[i];
    if(p.location!="bottom") continue;
    found++;
    p.lengthMode="fill";
    p.alignment="center";
    p.height=48;
    var ws=p.widgets();
    var menu=[], left=[], spacers=[], tray=[], clock=[], end=[];
    for(var j=0;j<ws.length;j++){
        var w=ws[j], t=w.type;
        if(t=="org.kde.plasma.kickoff" || t=="org.kde.plasma.kicker" || t=="org.kde.plasma.kickerdash") menu.push(w);
        else if(t=="org.kde.plasma.panelspacer" || t=="org.kde.plasma.marginsseparator") spacers.push(w);
        else if(t=="org.kde.plasma.systemtray" || t=="org.kde.plasma.volume" || t=="org.kde.plasma.networkmanagement" || t=="org.kde.plasma.battery") tray.push(w);
        else if(t=="org.kde.plasma.digitalclock" || t=="org.kde.plasma.analogclock") clock.push(w);
        else if(t=="org.kde.plasma.showdesktop" || t=="org.kde.plasma.minimizeall") end.push(w);
        else left.push(w);
    }
    if(!menu.length && knownWidgetTypes.includes("org.kde.plasma.kickoff"))
        menu.push(p.addWidget("org.kde.plasma.kickoff"));
    if(!left.some(function(w){return w.type=="org.kde.plasma.icontasks" || w.type=="org.kde.plasma.taskmanager";})){
        var taskType=knownWidgetTypes.includes("org.kde.plasma.icontasks")?"org.kde.plasma.icontasks":"org.kde.plasma.taskmanager";
        if(knownWidgetTypes.includes(taskType))left.push(p.addWidget(taskType));
    }
    if(!tray.some(function(w){return w.type=="org.kde.plasma.systemtray";}) && knownWidgetTypes.includes("org.kde.plasma.systemtray"))
        tray.push(p.addWidget("org.kde.plasma.systemtray"));
    if(!clock.length && knownWidgetTypes.includes("org.kde.plasma.digitalclock"))
        clock.push(p.addWidget("org.kde.plasma.digitalclock"));
    var flexible=spacers.filter(function(w){return w.type=="org.kde.plasma.panelspacer";});
    if(!flexible.length && knownWidgetTypes.includes("org.kde.plasma.panelspacer")){
        var spacer=p.addWidget("org.kde.plasma.panelspacer");
        spacers.push(spacer); flexible.push(spacer);
    }
    if(flexible.length){
        flexible[0].currentConfigGroup=["General"];
        flexible[0].writeConfig("expanding",true);
        flexible[0].reloadConfig();
    }
    var order=menu.concat(left,spacers,tray,clock,end);
    for(var j=0;j<order.length;j++){order[j].index=j;}
    print("DDD panel "+p.id+" order: "+order.map(function(w){return w.type;}).join(", "));
}
if(!found) throw new Error("No bottom panel available");
JS
)
for attempt in $(seq 1 30); do
    if timeout 5 gdbus call --session --dest org.kde.plasmashell --object-path /PlasmaShell --method org.kde.PlasmaShell.evaluateScript "$js"; then
        touch "$stamp"
        echo "Panel migration requested successfully; see plasmashell log and screen to verify final geometry."
        exit 0
    fi
    sleep 1
done
echo "Panel migration failed; retry on next launch"
exit 1
