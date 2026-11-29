#include <stdio.h>
#include <string.h>
int main(void) { char buf[32]; if (snprintf(buf,sizeof(buf),"%s-%d","x86_64",42)!=9 || strcmp(buf,"x86_64-42")) return 1; puts("FEX dynamic libc workload PASS"); return 0; }
