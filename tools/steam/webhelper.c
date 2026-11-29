/* Steam-only glibc preload: adapt CEF browser launch under Android PRoot.
 * Inspired by the launch architecture in DroidDeck tools/linuxfs/preload/webhelper.c.
 * Do not modify Valve executables, renderer subprocesses or other programs.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <spawn.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static char **adapt(const char *path, char *const argv[], char **features) {
    *features = NULL;
    if (!path || !argv || !argv[0]) return NULL;
    const char *base = strrchr(path, '/');
    base = base ? base + 1 : path;
    if (strcmp(base, "steamwebhelper")) return NULL;
    size_t n=0, used=0;
    const char *disabled=NULL;
    for (; argv[n]; ++n) {
        if (n && !strncmp(argv[n], "--type=", 7)) return NULL;
        if (n && !strncmp(argv[n], "--disable-features=", 19)) disabled=argv[n]+19;
    }
    char **out=calloc(n+12,sizeof(*out));
    if (!out) return NULL;
    const char *extra="AudioServiceOutOfProcess";
    size_t length=19+(disabled?strlen(disabled)+1:0)+strlen(extra)+1;
    *features=malloc(length);
    if (!*features) { free(out); return NULL; }
    strcpy(*features,"--disable-features=");
    if(disabled && *disabled) { strcat(*features,disabled); strcat(*features,","); }
    strcat(*features,extra);
    out[used++]=argv[0];
    for(size_t i=1;i<n;i++) {
        const char *v=argv[i];
        if(!strncmp(v,"--disable-features=",19) ||
           !strncmp(v,"--ozone-platform=",17) ||
           !strncmp(v,"--use-gl=",9) || !strncmp(v,"--use-angle=",12) ||
           !strcmp(v,"--no-sandbox") || !strcmp(v,"--disable-setuid-sandbox") ||
           !strcmp(v,"--no-zygote") || !strcmp(v,"--disable-dev-shm-usage") ||
           !strcmp(v,"--disable-gpu") || !strcmp(v,"--disable-gpu-compositing") ||
           !strcmp(v,"--in-process-gpu")) continue;
        out[used++]=argv[i];
    }
    out[used++]="--no-sandbox";
    out[used++]="--disable-setuid-sandbox";
    out[used++]="--no-zygote";
    out[used++]="--disable-dev-shm-usage";
    out[used++]="--disable-gpu";
    out[used++]="--disable-gpu-compositing";
    out[used++]="--in-process-gpu";
    out[used++]="--ozone-platform=x11";
    out[used++]=*features;
    out[used]=NULL;
    static const char note[]="[DDD] Steam webhelper: adapted X11 software browser arguments\n";
    ssize_t written = write(2,note,sizeof(note)-1);
    (void)written;
    return out;
}

int execve(const char *path, char *const argv[], char *const envp[]) {
    int (*real)(const char *,char *const[],char *const[])=dlsym(RTLD_NEXT,"execve");
    if(!real){errno=ENOSYS;return -1;}
    char *features; char **out=adapt(path,argv,&features);
    int rc=real(path,out?out:argv,envp), saved=errno;
    free(features);free(out);errno=saved;return rc;
}
int execv(const char *path,char *const argv[]) {
    extern char **environ;
    return execve(path,argv,environ);
}
int execvp(const char *path,char *const argv[]) {
    int (*real)(const char *,char *const[])=dlsym(RTLD_NEXT,"execvp");
    if(!real){errno=ENOSYS;return -1;}
    char *features; char **out=adapt(path,argv,&features);
    int rc=real(path,out?out:argv), saved=errno;
    free(features);free(out);errno=saved;return rc;
}
typedef int (*spawn_fn)(pid_t *,const char *,const posix_spawn_file_actions_t *,const posix_spawnattr_t *,char *const[],char *const[]);
static int spawn_call(const char *symbol,pid_t *pid,const char *path,const posix_spawn_file_actions_t *fa,const posix_spawnattr_t *attr,char *const argv[],char *const envp[]) {
    spawn_fn real=dlsym(RTLD_NEXT,symbol);
    if(!real)return ENOSYS;
    char *features;char **out=adapt(path,argv,&features);
    int rc=real(pid,path,fa,attr,out?out:argv,envp);
    free(features);free(out);return rc;
}
int posix_spawn(pid_t *pid,const char *path,const posix_spawn_file_actions_t *fa,const posix_spawnattr_t *attr,char *const argv[],char *const envp[]) {
    return spawn_call("posix_spawn",pid,path,fa,attr,argv,envp);
}
int posix_spawnp(pid_t *pid,const char *path,const posix_spawn_file_actions_t *fa,const posix_spawnattr_t *attr,char *const argv[],char *const envp[]) {
    return spawn_call("posix_spawnp",pid,path,fa,attr,argv,envp);
}
