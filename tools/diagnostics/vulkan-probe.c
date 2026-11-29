#include <vulkan/vulkan.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
static int test_device(PFN_vkGetInstanceProcAddr get, VkInstance inst, VkPhysicalDevice phys) {
    PFN_vkGetPhysicalDeviceQueueFamilyProperties families=(PFN_vkGetPhysicalDeviceQueueFamilyProperties)get(inst,"vkGetPhysicalDeviceQueueFamilyProperties");
    PFN_vkCreateDevice create=(PFN_vkCreateDevice)get(inst,"vkCreateDevice");
    PFN_vkGetDeviceProcAddr gd=(PFN_vkGetDeviceProcAddr)get(inst,"vkGetDeviceProcAddr");
    if(!families || !create || !gd) return 0;
    uint32_t n=0; families(phys,&n,NULL);
    if(!n || n>256) return 0;
    VkQueueFamilyProperties *props=calloc(n,sizeof(*props));
    if(!props) return 0;
    families(phys,&n,props);
    uint32_t index=0;
    while(index<n && (!(props[index].queueFlags & VK_QUEUE_GRAPHICS_BIT)||!props[index].queueCount)) index++;
    free(props);
    if(index==n) {puts("No graphics queue");return 0;}
    float priority=1.0f;
    VkDeviceQueueCreateInfo qi={.sType=VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,.queueFamilyIndex=index,.queueCount=1,.pQueuePriorities=&priority};
    VkDeviceCreateInfo ci={.sType=VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,.queueCreateInfoCount=1,.pQueueCreateInfos=&qi};
    VkDevice dev=VK_NULL_HANDLE; VkResult r=create(phys,&ci,NULL,&dev);
    printf("vkCreateDevice=%d\n",r);
    if(r!=VK_SUCCESS)return 0;
    PFN_vkGetDeviceQueue queue=(PFN_vkGetDeviceQueue)gd(dev,"vkGetDeviceQueue");
    PFN_vkQueueSubmit submit=(PFN_vkQueueSubmit)gd(dev,"vkQueueSubmit");
    PFN_vkQueueWaitIdle idle=(PFN_vkQueueWaitIdle)gd(dev,"vkQueueWaitIdle");
    PFN_vkDestroyDevice destroy=(PFN_vkDestroyDevice)gd(dev,"vkDestroyDevice");
    int ok=0;
    if(queue && submit && idle){
        VkQueue q=VK_NULL_HANDLE; queue(dev,index,0,&q);
        if(q){ VkSubmitInfo si={.sType=VK_STRUCTURE_TYPE_SUBMIT_INFO};r=submit(q,1,&si,VK_NULL_HANDLE);printf("vkQueueSubmit=%d\n",r);if(r==VK_SUCCESS){r=idle(q);printf("vkQueueWaitIdle=%d\n",r);ok=r==VK_SUCCESS;}}
    }
    if(destroy)destroy(dev,NULL);
    return ok;
}
int main(int argc,char **argv) {
    int full=argc>1 && !strcmp(argv[1],"--device");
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
            if(p.deviceType==VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU || p.deviceType==VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU) { if(!full || test_device(get,inst,devices[i])) hardware=1; }
        }
        free(devices);
    }
    if(destroy)destroy(inst,NULL);
    return hardware?0:5;
}
