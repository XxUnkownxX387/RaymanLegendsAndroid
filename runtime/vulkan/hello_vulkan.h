#pragma once

#include <android/native_window.h>
#include <vulkan/vulkan.h>

#include <atomic>
#include <cstdint>
#include <thread>
#include <vector>

namespace rl {

/**
 * Preuve de bout en bout de la mission 1 : initialise Vulkan sur une ANativeWindow,
 * crée une swapchain et présente une couleur unie jusqu'à l'arrêt.
 *
 * Aucun code de jeu, aucune donnée propriétaire.
 */
class HelloVulkan {
public:
    HelloVulkan() = default;
    ~HelloVulkan();

    HelloVulkan(const HelloVulkan&) = delete;
    HelloVulkan& operator=(const HelloVulkan&) = delete;

    bool start(ANativeWindow* window);
    void stop();

private:
    void run();
    bool initVulkan();
    void destroyVulkan();

    bool createSwapchain();
    void destroySwapchain();
    bool recreateSwapchain();
    bool drawFrame();

    ANativeWindow* window_ = nullptr;
    std::thread thread_;
    std::atomic<bool> running_{false};

    VkInstance instance_ = VK_NULL_HANDLE;
    VkSurfaceKHR surface_ = VK_NULL_HANDLE;
    VkPhysicalDevice physicalDevice_ = VK_NULL_HANDLE;
    VkDevice device_ = VK_NULL_HANDLE;
    VkQueue queue_ = VK_NULL_HANDLE;
    uint32_t queueFamily_ = 0;

    VkSwapchainKHR swapchain_ = VK_NULL_HANDLE;
    VkFormat format_ = VK_FORMAT_UNDEFINED;
    VkExtent2D extent_{0, 0};
    VkRenderPass renderPass_ = VK_NULL_HANDLE;
    VkCommandPool commandPool_ = VK_NULL_HANDLE;

    std::vector<VkImage> images_;
    std::vector<VkImageView> imageViews_;
    std::vector<VkFramebuffer> framebuffers_;
    std::vector<VkCommandBuffer> commandBuffers_;
    std::vector<VkSemaphore> renderFinished_;
    std::vector<VkFence> imagesInFlight_;

    static constexpr uint32_t kFramesInFlight = 2;
    std::vector<VkSemaphore> imageAvailable_;
    std::vector<VkFence> inFlight_;
    uint32_t frameIndex_ = 0;
};

} // namespace rl
