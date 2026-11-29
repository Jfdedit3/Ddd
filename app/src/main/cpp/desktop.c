#include <SDL.h>
#include <jni.h>
#include <stdint.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <errno.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <arpa/inet.h>

static int send_all(int fd, const void *buf, size_t n) {
    const unsigned char *p = buf;
    while (n) {
        ssize_t k = send(fd, p, n, MSG_NOSIGNAL);
        if (k < 0 && errno == EINTR) continue;
        if (k <= 0) return -1;
        p += k; n -= (size_t)k;
    }
    return 0;
}
static void event(int fd, int32_t kind, int32_t a, int32_t b, int32_t c) {
    int32_t data[4] = {kind,a,b,c};
    if (fd >= 0) send_all(fd, data, sizeof data);
}
static uint32_t be32(const unsigned char *p) {
    return ((uint32_t)p[0]<<24)|((uint32_t)p[1]<<16)|((uint32_t)p[2]<<8)|p[3];
}
static int open_input(int port, const char *token) {
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) return -1;
    struct sockaddr_in address = {0};
    address.sin_family = AF_INET;
    address.sin_port = htons(port);
    address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    struct timeval timeout = {1, 0};
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof timeout);
    if (connect(fd, (struct sockaddr*)&address, sizeof address) || send_all(fd, token, 32)) {
        close(fd); return -1;
    }
    return fd;
}
static int xkey(SDL_Keycode k) {
    if (k >= SDLK_F1 && k <= SDLK_F12) return 0xffbe + k-SDLK_F1;
    switch(k) {
        case SDLK_BACKSPACE: return 0xff08; case SDLK_TAB: return 0xff09;
        case SDLK_RETURN: case SDLK_KP_ENTER: return 0xff0d;
        case SDLK_ESCAPE: return 0xff1b; case SDLK_DELETE: return 0xffff;
        case SDLK_HOME: return 0xff50; case SDLK_LEFT: return 0xff51;
        case SDLK_UP: return 0xff52; case SDLK_RIGHT: return 0xff53;
        case SDLK_DOWN: return 0xff54; case SDLK_PAGEUP: return 0xff55;
        case SDLK_PAGEDOWN: return 0xff56; case SDLK_END: return 0xff57;
        case SDLK_INSERT: return 0xff63;
        case SDLK_LSHIFT: return 0xffe1; case SDLK_RSHIFT: return 0xffe2;
        case SDLK_LCTRL: return 0xffe3; case SDLK_RCTRL: return 0xffe4;
        case SDLK_CAPSLOCK: return 0xffe5;
        case SDLK_LALT: return 0xffe9; case SDLK_RALT: return 0xffea;
        case SDLK_LGUI: return 0xffeb; case SDLK_RGUI: return 0xffec;
        default: return k >= 32 && k < 127 ? k : 0;
    }
}
static void text(int fd, const char *str) {
    const unsigned char *p = (const unsigned char*)str;
    while (*p) {
        uint32_t cp = *p++;
        if (cp >= 0xc2 && cp <= 0xdf && p[0]) {
            cp = ((cp & 31)<<6)|(p[0]&63); p++;
        } else if (cp >= 0xe0 && cp <= 0xef && p[0] && p[1]) {
            cp = ((cp&15)<<12)|((p[0]&63)<<6)|(p[1]&63); p+=2;
        } else if (cp >= 0xf0 && cp <= 0xf4 && p[0] && p[1] && p[2]) {
            cp = ((cp&7)<<18)|((p[0]&63)<<12)|((p[1]&63)<<6)|(p[2]&63); p+=3;
        }
        event(fd,5,(int32_t)cp,0,0);
    }
}
JNIEXPORT void JNICALL Java_com_ddd_ubuplasma_SdlDesktopActivity_requestKeyboard(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    SDL_Event e; SDL_zero(e); e.type=SDL_USEREVENT; SDL_PushEvent(&e);
}
JNIEXPORT void JNICALL Java_com_ddd_ubuplasma_SdlDesktopActivity_requestCloseWindow(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    SDL_Event e; SDL_zero(e); e.type=SDL_USEREVENT; e.user.code=1; SDL_PushEvent(&e);
}
JNIEXPORT void JNICALL Java_com_ddd_ubuplasma_PcKeyboard_sendKey(JNIEnv *env, jclass clazz, jint symbol, jboolean down) {
    (void)env; (void)clazz;
    SDL_Event e; SDL_zero(e); e.type=SDL_USEREVENT; e.user.code=2;
    e.user.data1=(void*)(intptr_t)symbol; e.user.data2=(void*)(intptr_t)(down ? 1 : 0);
    SDL_PushEvent(&e);
}
JNIEXPORT void JNICALL Java_com_ddd_ubuplasma_PcKeyboard_disableIme(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    SDL_Event e; SDL_zero(e); e.type=SDL_USEREVENT; e.user.code=3; SDL_PushEvent(&e);
}
int main(int argc, char **argv) {
    if (argc != 4 || strlen(argv[3]) != 32) return 1;
    SDL_SetHint(SDL_HINT_TOUCH_MOUSE_EVENTS, "0");
    SDL_SetHint(SDL_HINT_MOUSE_TOUCH_EVENTS, "0");
    if (SDL_Init(SDL_INIT_VIDEO|SDL_INIT_EVENTS) < 0) return 2;
    SDL_Window *win = SDL_CreateWindow("Ubuntu Plasma SDL", SDL_WINDOWPOS_UNDEFINED,
        SDL_WINDOWPOS_UNDEFINED, 1280,720, SDL_WINDOW_FULLSCREEN_DESKTOP|SDL_WINDOW_RESIZABLE);
    SDL_Renderer *renderer = win ? SDL_CreateRenderer(win,-1,SDL_RENDERER_ACCELERATED) : NULL;
    if (win && !renderer) renderer=SDL_CreateRenderer(win,-1,SDL_RENDERER_SOFTWARE);
    if (!win || !renderer) goto error;
    SDL_StopTextInput();
    int file=open(argv[1],O_RDONLY|O_CLOEXEC);
    if (file < 0) goto error;
    struct stat st;
    if (fstat(file,&st) || st.st_size < 100) { close(file); goto error; }
    size_t size=(size_t)st.st_size;
    unsigned char *map=mmap(NULL,size,PROT_READ,MAP_SHARED,file,0);
    close(file);
    if (map == MAP_FAILED) goto error;
    uint32_t header=be32(map), version=be32(map+4), format=be32(map+8);
    uint32_t w=be32(map+16), h=be32(map+20), order=be32(map+28);
    uint32_t bpp=be32(map+44), pitch=be32(map+48), colors=be32(map+76);
    uint32_t red=be32(map+56), green=be32(map+60), blue=be32(map+64);
    uint64_t offset=(uint64_t)header+12ULL*colors;
    if (version != 7 || format != 2 || header < 100 || w==0 || h==0 || w>4096 || h>4096 ||
        bpp!=32 || order!=0 || red!=0xff0000 || green!=0xff00 || blue!=0xff ||
        pitch < w*4 || offset+(uint64_t)pitch*h>size) {
        SDL_Log("Unsupported XWD layout %ux%u, bpp=%u order=%u pitch=%u",w,h,bpp,order,pitch);
        munmap(map,size); goto error;
    }
    SDL_Texture *texture=SDL_CreateTexture(renderer,SDL_PIXELFORMAT_XRGB8888,SDL_TEXTUREACCESS_STREAMING,(int)w,(int)h);
    if (!texture) { munmap(map,size); goto error; }
    SDL_SetTextureBlendMode(texture,SDL_BLENDMODE_NONE);
    SDL_RenderSetLogicalSize(renderer,(int)w,(int)h);
    int fd=open_input(atoi(argv[2]),argv[3]);
    if (fd<0) { SDL_DestroyTexture(texture); munmap(map,size); goto error; }
    int running=1;
    SDL_FingerID primary=0, secondary=0;
    int fingers=0, multi=0, dragging=0, cancelled=0;
    float sx=0, sy=0, secondX=0, secondY=0;
    int gx=0, gy=0;
    Uint32 downTime=0;
    while (running) {
        Uint32 frame=SDL_GetTicks();
        SDL_Event e;
        while (SDL_PollEvent(&e)) {
            switch(e.type) {
                case SDL_QUIT: running=0; break;
                case SDL_USEREVENT:
                    if(e.user.code == 1) {
                        event(fd,4,0xffe9,1,0);
                        event(fd,4,0xffc1,1,0);
                        event(fd,4,0xffc1,0,0);
                        event(fd,4,0xffe9,0,0);
                    } else if(e.user.code == 2) {
                        event(fd,4,(int32_t)(intptr_t)e.user.data1,(int32_t)(intptr_t)e.user.data2,0);
                    } else if(e.user.code == 3) { SDL_StopTextInput(); }
                    else if(SDL_IsTextInputActive()) SDL_StopTextInput(); else SDL_StartTextInput();
                    break;
                case SDL_FINGERDOWN: {
                    float x=e.tfinger.x, y=e.tfinger.y;
                    if (fingers==0) {
                        primary=e.tfinger.fingerId; fingers=1; multi=dragging=cancelled=0;
                        sx=x; sy=y; downTime=SDL_GetTicks();
                        gx=SDL_clamp((int)(x*w),0,(int)w-1);
                        gy=SDL_clamp((int)(y*h),0,(int)h-1);
                        event(fd,1,gx,gy,0);
                    } else if(fingers==1 && !multi) {
                        secondary=e.tfinger.fingerId; fingers=2; multi=1;
                        secondX=x; secondY=y;
                        if(dragging) { event(fd,2,1,0,0); dragging=0; cancelled=1; }
                    } else { fingers++; cancelled=1; }
                    break;
                }
                case SDL_FINGERMOTION: {
                    float x=e.tfinger.x, y=e.tfinger.y;
                    if(e.tfinger.fingerId==primary) {
                        if(multi) {
                            if(fabsf(x-sx)*w>18 || fabsf(y-sy)*h>18) cancelled=1;
                        } else if(fingers==1) {
                            if(!dragging && (fabsf(x-sx)*w>12 || fabsf(y-sy)*h>12)) {
                                event(fd,2,1,1,0); dragging=1;
                            }
                            if(dragging) event(fd,1,SDL_clamp((int)(x*w),0,(int)w-1),SDL_clamp((int)(y*h),0,(int)h-1),0);
                        }
                    } else if(multi && e.tfinger.fingerId==secondary) {
                        if(fabsf(x-secondX)*w>18 || fabsf(y-secondY)*h>18) cancelled=1;
                    }
                    break;
                }
                case SDL_FINGERUP:
                    if(fingers>0) {
                        fingers--;
                        if(!multi && dragging) { event(fd,2,1,0,0); dragging=0; }
                        else if(fingers==0 && !cancelled && SDL_GetTicks()-downTime<650) {
                            int btn=multi?3:1;
                            event(fd,1,gx,gy,0); event(fd,2,btn,1,0); event(fd,2,btn,0,0);
                        }
                        if(fingers==0) { multi=dragging=cancelled=0; }
                    }
                    break;
                case SDL_WINDOWEVENT:
                    if(e.window.event==SDL_WINDOWEVENT_FOCUS_LOST) {
                        if(dragging) event(fd,2,1,0,0);
                        fingers=multi=dragging=cancelled=0;
                    }
                    break;
                case SDL_MOUSEMOTION: if(e.motion.which!=SDL_TOUCH_MOUSEID) event(fd,1,e.motion.x,e.motion.y,0); break;
                case SDL_MOUSEBUTTONDOWN: case SDL_MOUSEBUTTONUP:
                    if(e.button.which!=SDL_TOUCH_MOUSEID && e.button.button<=3) {
                        event(fd,1,e.button.x,e.button.y,0);
                        event(fd,2,e.button.button,e.type==SDL_MOUSEBUTTONDOWN,0);
                    } break;
                case SDL_MOUSEWHEEL: event(fd,3,e.wheel.y,e.wheel.x,0); break;
                case SDL_KEYDOWN: case SDL_KEYUP: {
                    SDL_Keycode k=e.key.keysym.sym; int symbol=xkey(k);
                    if (k==SDLK_AC_BACK) { if(e.type==SDL_KEYUP) running=0; break; }
                    int printable=k>=32 && k<127;
                    if(symbol && (!printable || !SDL_IsTextInputActive() ||
                        (e.key.keysym.mod & (KMOD_CTRL|KMOD_ALT|KMOD_GUI))))
                        event(fd,4,symbol,e.type==SDL_KEYDOWN,0);
                    break;
                }
                case SDL_TEXTINPUT: if(SDL_IsTextInputActive()) text(fd,e.text.text); break;
            }
        }
        if (!running) break;
        SDL_UpdateTexture(texture,NULL,map+offset,(int)pitch);
        SDL_RenderClear(renderer);
        SDL_RenderCopy(renderer,texture,NULL,NULL);
        SDL_RenderPresent(renderer);
        Uint32 elapsed=SDL_GetTicks()-frame;
        if(elapsed<33) SDL_Delay(33-elapsed);
    }
    close(fd); SDL_DestroyTexture(texture); munmap(map,size);
    SDL_DestroyRenderer(renderer); SDL_DestroyWindow(win); SDL_Quit(); return 0;
error:
    SDL_Log("SDL desktop initialization failed: %s",SDL_GetError());
    SDL_ShowSimpleMessageBox(SDL_MESSAGEBOX_ERROR,"Ubuntu SDL","Impossible d'ouvrir le framebuffer ou le canal d'entrée. Consultez le journal.",win);
    if(renderer) SDL_DestroyRenderer(renderer);
    if(win) SDL_DestroyWindow(win);
    SDL_Quit(); return 1;
}
