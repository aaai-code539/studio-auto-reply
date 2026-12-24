import contextlib
import io
import sys
import time
import traceback


def execute(source, script_id, api, cancelled, timeout_ms):
    output = io.StringIO()
    deadline = time.monotonic() + max(1, int(timeout_ms)) / 1000.0
    previous_trace = sys.gettrace()

    def execution_guard(frame, event, arg):
        if event == "line":
            if cancelled.get():
                raise KeyboardInterrupt("STUDIO script execution cancelled")
            if time.monotonic() > deadline:
                raise TimeoutError("STUDIO Python execution time limit exceeded")
        return execution_guard

    namespace = {
        "__name__": "__studio_script__",
        "__file__": str(script_id),
        "Bot": api,
    }

    try:
        sys.settrace(execution_guard)
        with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            compiled = compile(source, str(script_id), "exec")
            exec(compiled, namespace, namespace)
        return "OK\n" + output.getvalue()[:8000]
    except BaseException:
        return "ERROR\n" + (output.getvalue() + traceback.format_exc())[-8000:]
    finally:
        sys.settrace(previous_trace)
