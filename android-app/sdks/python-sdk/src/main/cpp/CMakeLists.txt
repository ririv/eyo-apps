cmake_minimum_required(VERSION 3.22.1)
project(pythonruntime_jni)

add_library(pythonruntime_jni SHARED python_runtime_jni.cpp)

set(PYTHON_INCLUDE_DIR "${PYTHON_EXTRACT_DIR}/${ANDROID_ABI}/prefix/include/python${PYTHON_VERSION}")
set(PYTHON_LIBRARY "${PYTHON_EXTRACT_DIR}/${ANDROID_ABI}/prefix/lib/libpython${PYTHON_VERSION}.so")

add_library(python3 SHARED IMPORTED)
set_target_properties(python3 PROPERTIES IMPORTED_LOCATION "${PYTHON_LIBRARY}")

target_include_directories(pythonruntime_jni PRIVATE "${PYTHON_INCLUDE_DIR}")
target_link_libraries(pythonruntime_jni python3 log android)
