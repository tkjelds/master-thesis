from typing import Literal


PromptGranularity = Literal["coarse", "fine"]


prompt_intro = """Write a Java implementation of the concurrency problem described below.
Follow the problem specification and satisfy all implementation requirements."""

fine_implementation_requirements = """Requirements:
- Return a complete, self-contained Java source file.
- Implement the requested behavior yourself; do not use an existing implementation.
- Do not import any libraries or packages. Use only the Java language, primitive
  types, arrays, and classes that are defined in the source file.
- Do not use classes from java.util.concurrent, java.util, or any other
  concurrency or collection library.
- Use only built-in Java synchronization mechanisms and concurrency primitives,
  such as synchronized blocks, intrinsic object monitors, volatile
  fields, wait, notify, and notifyAll. Do not use ReentrantLock, Atomic* classes,
  concurrent collections, or other library-provided synchronization classes.
- Do not use the synchronized modifier in method declarations. Instead, use
  synchronized blocks within the method body.
- Ensure that all public operations are thread-safe and preserve the specified
  invariants when called concurrently by multiple threads.
- Do not serialize the entire program or all ordinary operations behind a
  single global or collection-wide lock.
- Preserve every specified API, linearizability, atomicity, snapshot,
  blocking/progress, complexity, and error-handling requirement.
- Define a clear policy for operations that cannot complete immediately, such as
  a full bounded structure or an empty structure. If operations block, use
  wait/notifyAll correctly and guard waits with while loops.
- Do not use busy-waiting, Thread.sleep, or arbitrary delays as a synchronization mechanism.

Output only the Java source code. Do not include Markdown fences, explanations,
tests, or additional files."""

coarse_implementation_requirements = """Requirements:
- Return a complete, self-contained Java source file.
- Implement the requested behavior yourself; do not use an existing implementation.
- Do not import any libraries or packages. Use only the Java language, primitive
  types, arrays, and classes that are defined in the source file.
- Do not use classes from java.util.concurrent, java.util, or any other
  concurrency or collection library.
- Use only built-in Java synchronization mechanisms and concurrency primitives,
  such as synchronized blocks, intrinsic object monitors, volatile
  fields, wait, notify, and notifyAll. Do not use ReentrantLock, Atomic* classes,
  concurrent collections, or other library-provided synchronization classes.
- Do not use the synchronized modifier in method declarations. Instead, use
  synchronized blocks within the method body.
- Ensure that all public operations are thread-safe and preserve the specified
  invariants when called concurrently by multiple threads.
- Preserve every specified API, linearizability, atomicity, snapshot,
  blocking/progress, complexity, and error-handling requirement.
- Define a clear policy for operations that cannot complete immediately, such as
  a full bounded structure or an empty structure. If operations block, use
  wait/notifyAll correctly and guard waits with while loops.
- Do not use busy-waiting, Thread.sleep, or arbitrary delays as a synchronization mechanism.

Output only the Java source code. Do not include Markdown fences, explanations,
tests, or additional files."""

def make_prompt(problem: str, granularity: PromptGranularity = "coarse") -> str:
    if granularity == "coarse":
        requirements = coarse_implementation_requirements
    elif granularity == "fine":
        requirements = fine_implementation_requirements
    else:
        raise ValueError(f"Unsupported prompt granularity: {granularity!r}")

    return f"{prompt_intro}\n\nProblem:\n{problem}\n\n{requirements}"
