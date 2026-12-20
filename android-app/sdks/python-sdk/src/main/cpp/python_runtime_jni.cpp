#include <Python.h>
#include <jni.h>
#include <limits.h>
#include <unistd.h>

#include <cerrno>
#include <cstring>
#include <string>
#include <vector>

namespace {

bool g_initialized = false;

std::string JStringToUtf8(JNIEnv *env, jstring value) {
    if (value == nullptr) {
        return "";
    }
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string result = chars ? chars : "";
    if (chars) {
        env->ReleaseStringUTFChars(value, chars);
    }
    return result;
}

std::vector<std::string> JObjectArrayToVector(JNIEnv *env, jobjectArray array) {
    std::vector<std::string> values;
    if (array == nullptr) {
        return values;
    }
    const jsize size = env->GetArrayLength(array);
    values.reserve(static_cast<size_t>(size));
    for (jsize i = 0; i < size; ++i) {
        jstring item = static_cast<jstring>(env->GetObjectArrayElement(array, i));
        values.push_back(JStringToUtf8(env, item));
        env->DeleteLocalRef(item);
    }
    return values;
}

void SetEnvironment(const std::vector<std::string> &env_pairs) {
    for (const auto &entry : env_pairs) {
        const size_t pos = entry.find('=');
        if (pos == std::string::npos) {
            continue;
        }
        std::string key = entry.substr(0, pos);
        std::string value = entry.substr(pos + 1);
        setenv(key.c_str(), value.c_str(), 1);
    }
}

std::string PyObjectToUtf8String(PyObject *object) {
    if (!object) {
        return "";
    }
    PyObject *utf8 = PyUnicode_AsEncodedString(object, "utf-8", "replace");
    if (!utf8) {
        PyErr_Clear();
        return "";
    }
    const char *bytes = PyBytes_AsString(utf8);
    std::string value = bytes ? bytes : "";
    Py_DECREF(utf8);
    return value;
}

jobject BuildResult(JNIEnv *env, int exit_code, const std::string &stdout_text, const std::string &stderr_text) {
    jclass result_class = env->FindClass("com/ririv/infinity/pythonsdk/runtime/jni/PythonResult");
    jmethodID ctor = env->GetMethodID(result_class, "<init>", "(ILjava/lang/String;Ljava/lang/String;)V");
    jstring j_stdout = env->NewStringUTF(stdout_text.c_str());
    jstring j_stderr = env->NewStringUTF(stderr_text.c_str());
    jobject result = env->NewObject(result_class, ctor, exit_code, j_stdout, j_stderr);
    env->DeleteLocalRef(j_stdout);
    env->DeleteLocalRef(j_stderr);
    env->DeleteLocalRef(result_class);
    return result;
}

void SetSysStreams(PyObject **out_stdout, PyObject **out_stderr) {
    PyObject *sys = PyImport_ImportModule("sys");
    PyObject *io = PyImport_ImportModule("io");
    PyObject *stdout_obj = PyObject_CallMethod(io, "StringIO", nullptr);
    PyObject *stderr_obj = PyObject_CallMethod(io, "StringIO", nullptr);
    PyObject_SetAttrString(sys, "stdout", stdout_obj);
    PyObject_SetAttrString(sys, "stderr", stderr_obj);
    Py_DECREF(sys);
    Py_DECREF(io);
    *out_stdout = stdout_obj;
    *out_stderr = stderr_obj;
}

void SetSysArgv(const std::vector<std::string> &argv) {
    PyObject *list = PyList_New(static_cast<Py_ssize_t>(argv.size()));
    for (size_t i = 0; i < argv.size(); ++i) {
        PyObject *item = PyUnicode_DecodeFSDefault(argv[i].c_str());
        if (!item) {
            item = PyUnicode_FromString(argv[i].c_str());
        }
        PyList_SetItem(list, static_cast<Py_ssize_t>(i), item);
    }
    PySys_SetObject("argv", list);
    Py_DECREF(list);
}

}  // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_ririv_infinity_pythonsdk_runtime_jni_PythonRuntime_nativeInitialize(
    JNIEnv *env,
    jobject /* thiz */,
    jstring python_home,
    jobjectArray python_paths) {
    if (g_initialized) {
        return;
    }

    const std::string python_home_utf8 = JStringToUtf8(env, python_home);
    const std::vector<std::string> paths = JObjectArrayToVector(env, python_paths);

    setenv("PYTHONHOME", python_home_utf8.c_str(), 1);
    setenv("PYTHONUTF8", "1", 1);
    setenv("PYTHONDONTWRITEBYTECODE", "1", 1);

    PyConfig config;
    PyConfig_InitPythonConfig(&config);
    config.isolated = 1;
    config.use_environment = 0;
    config.module_search_paths_set = 1;

    wchar_t *home_wide = Py_DecodeLocale(python_home_utf8.c_str(), nullptr);
    PyConfig_SetString(&config, &config.home, home_wide);
    PyMem_RawFree(home_wide);

    for (const auto &path : paths) {
        wchar_t *path_wide = Py_DecodeLocale(path.c_str(), nullptr);
        PyWideStringList_Append(&config.module_search_paths, path_wide);
        PyMem_RawFree(path_wide);
    }

    // Initialize argv via PyConfig (PEP 587) to avoid deprecated PySys_SetArgvEx.
    // We still override sys.argv per execution, but this sets a valid default.
    const char *default_argv[] = {"python"};
    PyStatus argv_status = PyConfig_SetBytesArgv(&config, 1, const_cast<char **>(default_argv));
    if (PyStatus_Exception(argv_status)) {
        PyConfig_Clear(&config);
        g_initialized = false;
        return;
    }

    PyStatus status = Py_InitializeFromConfig(&config);
    PyConfig_Clear(&config);
    if (PyStatus_Exception(status)) {
        g_initialized = false;
        return;
    }

    g_initialized = true;
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_ririv_infinity_pythonsdk_runtime_jni_PythonRuntime_nativeRunFile(
    JNIEnv *env,
    jobject /* thiz */,
    jstring path,
    jobjectArray argv,
    jobjectArray env_vars,
    jstring cwd) {
    if (!g_initialized) {
        return BuildResult(env, 1, "", "Python runtime is not initialized");
    }

    const std::string path_utf8 = JStringToUtf8(env, path);
    const std::vector<std::string> argv_utf8 = JObjectArrayToVector(env, argv);
    const std::vector<std::string> env_pairs = JObjectArrayToVector(env, env_vars);
    const std::string cwd_utf8 = JStringToUtf8(env, cwd);

    SetEnvironment(env_pairs);

    char original_cwd[PATH_MAX];
    bool restore_cwd = false;
    if (!cwd_utf8.empty()) {
        if (getcwd(original_cwd, sizeof(original_cwd)) != nullptr) {
            restore_cwd = true;
        }
        chdir(cwd_utf8.c_str());
    }

    PyGILState_STATE state = PyGILState_Ensure();

    PyObject *stdout_obj = nullptr;
    PyObject *stderr_obj = nullptr;
    SetSysStreams(&stdout_obj, &stderr_obj);

    SetSysArgv(argv_utf8);

    int exit_code = 0;
    FILE *file = fopen(path_utf8.c_str(), "r");
    if (!file) {
        exit_code = 2;
        std::string error = "Failed to open file: ";
        error += path_utf8;
        error += " (";
        error += std::strerror(errno);
        error += ")";
        PyObject_CallMethod(stderr_obj, "write", "s", error.c_str());
    } else {
        int run_result = PyRun_SimpleFileExFlags(file, path_utf8.c_str(), 1, nullptr);
        if (run_result != 0 || PyErr_Occurred()) {
            PyErr_Print();
            exit_code = 1;
        }
    }

    PyObject *stdout_value = PyObject_CallMethod(stdout_obj, "getvalue", nullptr);
    PyObject *stderr_value = PyObject_CallMethod(stderr_obj, "getvalue", nullptr);
    std::string stdout_text = PyObjectToUtf8String(stdout_value);
    std::string stderr_text = PyObjectToUtf8String(stderr_value);
    Py_XDECREF(stdout_value);
    Py_XDECREF(stderr_value);
    Py_DECREF(stdout_obj);
    Py_DECREF(stderr_obj);

    PyGILState_Release(state);

    if (restore_cwd) {
        chdir(original_cwd);
    }

    return BuildResult(env, exit_code, stdout_text, stderr_text);
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_ririv_infinity_pythonsdk_runtime_jni_PythonRuntime_nativeRunCode(
    JNIEnv *env,
    jobject /* thiz */,
    jstring code,
    jobjectArray argv,
    jobjectArray env_vars,
    jstring cwd) {
    if (!g_initialized) {
        return BuildResult(env, 1, "", "Python runtime is not initialized");
    }

    const std::string code_utf8 = JStringToUtf8(env, code);
    const std::vector<std::string> argv_utf8 = JObjectArrayToVector(env, argv);
    const std::vector<std::string> env_pairs = JObjectArrayToVector(env, env_vars);
    const std::string cwd_utf8 = JStringToUtf8(env, cwd);

    SetEnvironment(env_pairs);

    char original_cwd[PATH_MAX];
    bool restore_cwd = false;
    if (!cwd_utf8.empty()) {
        if (getcwd(original_cwd, sizeof(original_cwd)) != nullptr) {
            restore_cwd = true;
        }
        chdir(cwd_utf8.c_str());
    }

    PyGILState_STATE state = PyGILState_Ensure();

    PyObject *stdout_obj = nullptr;
    PyObject *stderr_obj = nullptr;
    SetSysStreams(&stdout_obj, &stderr_obj);

    SetSysArgv(argv_utf8);

    int exit_code = 0;
    PyObject *globals = PyDict_New();
    PyDict_SetItemString(globals, "__name__", PyUnicode_FromString("__main__"));
    PyObject *result = PyRun_StringFlags(code_utf8.c_str(), Py_file_input, globals, globals, nullptr);
    if (!result || PyErr_Occurred()) {
        PyErr_Print();
        exit_code = 1;
    }
    Py_XDECREF(result);
    Py_DECREF(globals);

    PyObject *stdout_value = PyObject_CallMethod(stdout_obj, "getvalue", nullptr);
    PyObject *stderr_value = PyObject_CallMethod(stderr_obj, "getvalue", nullptr);
    std::string stdout_text = PyObjectToUtf8String(stdout_value);
    std::string stderr_text = PyObjectToUtf8String(stderr_value);
    Py_XDECREF(stdout_value);
    Py_XDECREF(stderr_value);
    Py_DECREF(stdout_obj);
    Py_DECREF(stderr_obj);

    PyGILState_Release(state);

    if (restore_cwd) {
        chdir(original_cwd);
    }

    return BuildResult(env, exit_code, stdout_text, stderr_text);
}
