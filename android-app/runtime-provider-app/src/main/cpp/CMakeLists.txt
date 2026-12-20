cmake_minimum_required(VERSION 3.22.1)

project(infinity_provider_wayland_exec C)

add_executable(provider_wayland_exec provider_wayland_exec.c)
set_target_properties(provider_wayland_exec PROPERTIES PREFIX "lib" SUFFIX ".so")
target_compile_options(provider_wayland_exec PRIVATE -Wall -Wextra -Werror)
