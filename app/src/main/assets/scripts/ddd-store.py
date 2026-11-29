#!/usr/bin/env python3
"""Local Ubuntu ARM64 APT application store."""
import os, re, subprocess, threading, queue, time
from pathlib import Path
import tkinter as tk
from tkinter import ttk, messagebox

CATALOG = [
    ("VLC","vlc","Multimédia","Lecteur vidéo et audio"),
    ("Audacity","audacity","Multimédia","Édition audio"),
    ("Kdenlive","kdenlive","Multimédia","Montage vidéo"),
    ("GIMP","gimp","Création","Retouche d'images"),
    ("Inkscape","inkscape","Création","Dessin vectoriel"),
    ("Krita","krita","Création","Peinture numérique"),
    ("LibreOffice Writer","libreoffice-writer","Bureautique","Traitement de texte"),
    ("LibreOffice Calc","libreoffice-calc","Bureautique","Tableur"),
    ("LibreOffice Impress","libreoffice-impress","Bureautique","Présentations"),
    ("Kate","kate","Développement","Éditeur de code"),
    ("Geany","geany","Développement","IDE léger"),
    ("Git","git","Développement","Gestion de versions"),
    ("FileZilla","filezilla","Internet","Client FTP/SFTP"),
    ("Thunderbird","thunderbird","Internet","Messagerie"),
    ("Brave","brave-browser","Internet","Navigateur, dépôt Brave requis"),
    ("Dolphin","dolphin","Utilitaires","Gestionnaire de fichiers"),
    ("Ark","ark","Utilitaires","Gestionnaire d'archives"),
    ("Okular","okular","Utilitaires","Lecteur PDF"),
    ("Gwenview","gwenview","Création","Visionneuse"),
    ("KCalc","kcalc","Utilitaires","Calculatrice"),
    ("KPatience","kpat","Jeux","Jeux de cartes"),
    ("SuperTux","supertux","Jeux","Jeu de plateforme"),
]
SAFE_REMOVE={x[1] for x in CATALOG}-{ "git","dolphin" }
PKG=re.compile(r"^[a-z0-9][a-z0-9+.-]{0,127}$")
LOG=Path("/root/.local/state/ddd/store.log")
BG="#111827"; PANEL="#1f2937"; FG="#f3f4f6"; MUTED="#9ca3af"
root=tk.Tk(); root.title("Ddd Store — Ubuntu ARM64"); root.geometry("1040x630"); root.minsize(680,450); root.configure(bg=BG)
style=ttk.Style(root); style.theme_use("clam")
style.configure(".",background=PANEL,foreground=FG,fieldbackground=PANEL,font=("DejaVu Sans",11))
style.configure("Treeview",background=PANEL,fieldbackground=PANEL,foreground=FG,rowheight=36)
style.configure("Treeview.Heading",background="#374151",foreground=FG)
style.map("Treeview",background=[("selected","#166534")],foreground=[("selected","white")])
style.configure("TButton",padding=7); style.configure("TEntry",padding=7)
events=queue.Queue(); busy=False; generation=0; rows={}; installed=set()
mode=tk.StringVar(value="Toutes"); query=tk.StringVar()
status=tk.StringVar(value="Chargement…"); detail=tk.StringVar(value="Sélectionne une application")
header=tk.Frame(root,bg=BG,padx=18,pady=12); header.pack(fill="x")
tk.Label(header,text="Ddd Store",font=("DejaVu Sans",24,"bold"),bg=BG,fg="#86efac").pack(side="left")
tk.Label(header,text="Applications Ubuntu ARM64",bg=BG,fg=MUTED).pack(side="left",padx=20)
searchbar=tk.Frame(root,bg=BG,padx=18); searchbar.pack(fill="x")
search=ttk.Entry(searchbar,textvariable=query); search.pack(side="left",fill="x",expand=True)
ttk.Button(searchbar,text="Rechercher",command=lambda:refresh(True)).pack(side="left",padx=6)
update=ttk.Button(searchbar,text="Actualiser les dépôts",command=lambda:perform("update")); update.pack(side="left")
body=tk.Frame(root,bg=BG,padx=18,pady=10); body.pack(fill="both",expand=True)
nav=tk.Frame(body,bg=PANEL,padx=8,pady=8); nav.pack(side="left",fill="y")
for cat in ["Toutes","Installées","Multimédia","Création","Bureautique","Développement","Internet","Utilitaires","Jeux"]:
    ttk.Radiobutton(nav,text=cat,value=cat,variable=mode,command=lambda:refresh()).pack(anchor="w",pady=5)
center=tk.Frame(body,bg=BG); center.pack(side="left",fill="both",expand=True,padx=(10,0))
tree=ttk.Treeview(center,columns=("name","pkg","state"),show="headings",selectmode="browse")
for col,label,width in [("name","Application",220),("pkg","Paquet",160),("state","État",105)]:
    tree.heading(col,text=label); tree.column(col,width=width,minwidth=75)
scroll=ttk.Scrollbar(center,orient="vertical",command=tree.yview); tree.configure(yscrollcommand=scroll.set)
scroll.pack(side="right",fill="y"); tree.pack(fill="both",expand=True)
tk.Label(root,textvariable=detail,bg=BG,fg=FG,anchor="w",wraplength=900,padx=18).pack(fill="x")
actions=tk.Frame(root,bg=BG,padx=18,pady=8); actions.pack(fill="x")
install=ttk.Button(actions,text="Installer",command=lambda:perform("install")); install.pack(side="left")
remove=ttk.Button(actions,text="Désinstaller",command=lambda:perform("remove")); remove.pack(side="left",padx=8)
progress=ttk.Progressbar(actions,mode="indeterminate"); progress.pack(side="right",fill="x",expand=True,padx=(16,0))
tk.Label(root,textvariable=status,bg=BG,fg=MUTED,anchor="w",padx=18).pack(fill="x")
logview=tk.Text(root,height=5,bg="#0b1220",fg=FG,font=("DejaVu Sans Mono",9),state="disabled"); logview.pack(fill="x",padx=18,pady=(3,12))

def selected():
    ids=tree.selection()
    return rows.get(ids[0]) if ids else None

def select(_=None):
    item=selected()
    detail.set(f"{item[0]} — {item[3]}" if item else "Sélectionne une application")
    install.configure(state="normal" if item and item[1] not in installed and not busy else "disabled")
    remove.configure(state="normal" if item and item[1] in installed and item[1] in SAFE_REMOVE and not busy else "disabled")

def capture(args,timeout=40):
    return subprocess.run(args,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,errors="replace",timeout=timeout)

def refresh(full=False):
    global generation
    generation+=1
    current=generation; q=query.get().strip()[:100].lower(); category=mode.get()
    def work():
        try:
            r=capture(["dpkg-query","-W","-f=${binary:Package} ${db:Status-Abbrev}\\n"])
            present={l.split()[0].split(":")[0] for l in r.stdout.splitlines() if len(l.split())>=2 and l.split()[1]=="ii"}
            items=[x for x in CATALOG if (category in ("Toutes","Installées",x[2])) and (category!="Installées" or x[1] in present) and (not q or q in " ".join(x).lower())]
            if full and q and category=="Toutes":
                result=capture(["apt-cache","search","--names-only","--",re.escape(q)])
                known={x[1] for x in items}
                for line in result.stdout.splitlines()[:300]:
                    name,sep,desc=line.partition(" - ")
                    if sep and PKG.fullmatch(name) and name not in known:
                        items.append((name,name,"Paquets",desc)); known.add(name)
            events.put(("catalog",current,items,present))
        except Exception as e: events.put(("catalog-error",current,str(e)))
    threading.Thread(target=work,daemon=True).start()

def perform(action):
    global busy
    if busy:return
    item=selected(); pkg=item[1] if item else ""
    if action!="update" and (not item or not PKG.fullmatch(pkg)):return
    if action=="remove" and (pkg not in SAFE_REMOVE or not messagebox.askyesno("Désinstallation",f"Désinstaller {item[0]} ?")):return
    if action=="install" and not messagebox.askyesno("Installation",f"Installer {item[0]} depuis les dépôts configurés ?"):return
    busy=True; select(); update.configure(state="disabled"); progress.start(12); status.set("Opération APT en cours…")
    def work():
        code=1
        try:
            LOG.parent.mkdir(parents=True,exist_ok=True)
            if LOG.exists() and LOG.stat().st_size>2*1024*1024: LOG.replace(LOG.with_suffix(".log.1"))
            env=dict(os.environ,DEBIAN_FRONTEND="noninteractive",LC_ALL="C")
            args=["apt-get","update"] if action=="update" else ["apt-get","-y","--no-remove","install",pkg] if action=="install" else ["apt-get","-y","remove",pkg]
            if action=="remove":
                plan=subprocess.run(["apt-get","-s","remove",pkg],env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,timeout=60)
                removed={l.split()[1].split(":")[0] for l in plan.stdout.splitlines() if l.startswith("Remv ")}
                if plan.returncode or removed!={pkg}: raise RuntimeError("Suppression refusée : d'autres paquets seraient affectés.")
            with LOG.open("a",encoding="utf-8") as log:
                log.write(time.strftime("\n%Y-%m-%d %H:%M:%S ")+" ".join(args)+"\n")
                proc=subprocess.Popen(args,env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,errors="replace",bufsize=1)
                for line in proc.stdout:
                    log.write(line); log.flush(); events.put(("line",line.rstrip()))
                code=proc.wait()
            if code==0 and action!="update":
                try: subprocess.run(["kbuildsycoca5"],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,timeout=30)
                except (OSError,subprocess.TimeoutExpired):pass
        except Exception as e: events.put(("line",str(e)))
        finally:events.put(("done",code))
    threading.Thread(target=work,daemon=True).start()

def tick():
    global busy,installed
    for _ in range(150):
        try:event=events.get_nowait()
        except queue.Empty:break
        kind=event[0]
        if kind=="catalog" and event[1]==generation:
            _,_,items,installed=event
            tree.delete(*tree.get_children()); rows.clear()
            for i,item in enumerate(items):
                key=str(i); rows[key]=item
                tree.insert("","end",iid=key,values=(item[0],item[1],"Installée" if item[1] in installed else "Non installée"))
            if not busy:status.set(f"{len(items)} résultats • APT Ubuntu")
            select()
        elif kind=="catalog-error" and event[1]==generation:status.set(event[2])
        elif kind=="line":
            logview.configure(state="normal"); logview.insert("end",event[1]+"\n"); logview.see("end")
            if int(logview.index("end-1c").split(".")[0])>500:logview.delete("1.0","100.0")
            logview.configure(state="disabled"); status.set(event[1][:140])
        elif kind=="done":
            busy=False; progress.stop(); update.configure(state="normal")
            status.set("Opération terminée" if event[1]==0 else "Échec APT — consulte le journal")
            if event[1]!=0:messagebox.showerror("Ddd Store","Opération échouée. Consulte les logs en bas.")
            refresh(bool(query.get().strip()))
    root.after(100,tick)

def close():
    if busy:messagebox.showinfo("Ddd Store","Une opération APT est en cours.")
    else:root.destroy()
tree.bind("<<TreeviewSelect>>",select); search.bind("<Return>",lambda _:refresh(True))
root.protocol("WM_DELETE_WINDOW",close); select(); refresh(); tick(); root.mainloop()
