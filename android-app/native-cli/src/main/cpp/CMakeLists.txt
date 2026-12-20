cmake_minimum_required(VERSION 3.22.1)

project(infinity_runtime_command C)

add_executable(runtime_command_exec runtime_command_exec.c)
set_target_properties(
    runtime_command_exec
    PROPERTIES
    OUTPUT_NAME "runtime_command_exec"
    PREFIX "lib"
    SUFFIX ".so"
)
target_compile_options(runtime_command_exec PRIVATE -Wall -Wextra -Werror)
# APK 会保留命令入口的符号；发布版在链接时去掉带有开发机路径的调试段。
target_link_options(runtime_command_exec PRIVATE "$<$<NOT:$<CONFIG:Debug>>:-Wl,--strip-debug>")
