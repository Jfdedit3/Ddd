#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <unistd.h>
#include <spawn.h>
#include <sys/wait.h>
extern char **environ;
int main(int argc,char **argv){
    if(strstr(argv[0],"steamwebhelper")){
        int child=0,nozygote=0,features=0;
        for(int i=1;i<argc;i++){
            if(!strcmp(argv[i],"--type=renderer"))child=1;
            if(!strcmp(argv[i],"--no-zygote"))nozygote=1;
            if(!strcmp(argv[i],"--disable-features=Existing,AudioServiceOutOfProcess"))features=1;
        }
        return child ? (nozygote?1:0) : (!(nozygote&&features));
    }
    char *browser[]={"steamwebhelper","--disable-features=Existing",NULL};
    char *child[]={"steamwebhelper","--type=renderer",NULL};
    pid_t pid;int status;
    if(posix_spawn(&pid,"./steamwebhelper",NULL,NULL,browser,environ))return 2;
    if(waitpid(pid,&status,0)<0||!WIFEXITED(status)||WEXITSTATUS(status))return 3;
    if(posix_spawn(&pid,"./steamwebhelper",NULL,NULL,child,environ))return 4;
    if(waitpid(pid,&status,0)<0||!WIFEXITED(status)||WEXITSTATUS(status))return 5;
    execve("./steamwebhelper",browser,environ);
    return 6;
}
