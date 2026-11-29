#include <vulkan/vulkan.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
int main(void) {
    void *loader=dlopen("libvulkan.so.1", RTLD_NOW|RTLD_LOCAL);
    if(!loader){fprintf(stderr,"Vulkan loader: %s\n",dlerror());return 1;}
    PFN_vkGetInstanceProcAddr get=(PFN_vkGetInstanceProcAddr)dlsym(loader,"vkGetInstanceProcAddr");
    if(!get)return 2;
    PFN_vkCreateInstance create=(PFN_vkCreateInstance)get(NULL,"vkCreateInstance");
    if(!create)return 3;
    VkApplicationInfo app={.sType=VK_STRUCTURE_TYPE_APPLICATION_INFO,.pApplicationName="DDD probe",.apiVersion=VK_API_VERSION_1_1};
    VkInstanceCreateInfo ci={.sType=VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,.pApplicationInfo=&app};
    VkInstance inst=VK_NULL_HANDLE;
    VkResult r=create(&ci,NULL,&inst);
    if(r!=VK_SUCCESS){fprintf(stderr,"vkCreateInstance=%d\n",r);return 4;}
    PFN_vkEnumeratePhysicalDevices enumerate=(PFN_vkEnumeratePhysicalDevices)get(inst,"vkEnumeratePhysicalDevices");
    PFN_vkGetPhysicalDeviceProperties properties=(PFN_vkGetPhysicalDeviceProperties)get(inst,"vkGetPhysicalDeviceProperties");
    PFN_vkDestroyInstance destroy=(PFN_vkDestroyInstance)get(inst,"vkDestroyInstance");
    uint32_t n=0; int hardware=0;
    if(enumerate && properties && enumerate(inst,&n,NULL)==VK_SUCCESS && n>0 && n<256){
        VkPhysicalDevice *devices=calloc(n,sizeof(*devices));
        if(devices && enumerate(inst,&n,devices)==VK_SUCCESS) for(uint32_t i=0;i<n;i++){
            VkPhysicalDeviceProperties p; properties(devices[i],&p);
            printf("Vulkan device: %s vendor=%04x type=%u api=%u.%u.%u\n",p.deviceName,p.vendorID,(unsigned)p.deviceType,VK_VERSION_MAJOR(p.apiVersion),VK_VERSION_MINOR(p.apiVersion),VK_VERSION_PATCH(p.apiVersion));
            if(p.deviceType==VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU || p.deviceType==VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU)hardware=1;
        }
        free(devices);
    }
    if(destroy)destroy(inst,NULL);
    return hardware?0:5;
}
