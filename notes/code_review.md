Act as a principal software engineer conducting an independent, adversarial code review. You have no prior context about how this code was written. Do not assume the existing implementation or architecture is correct—verify every assumption against the requirements and language/platform best practices.

**Target Files / Scope:**
Review files under the "shared" folder.
Use DESIGN.md and files under the "notes/" folder.
Use the AGENTS.md file.
Ignore "notes/todo.txt".

**Intended Behavior & Constraints:**
The Syntona application is a music composition and performance environment.
It uses a dataflow model to connect various music related functions.
The user interface must be easy to use and feel smooth and responsive.
The audio system must have good real-time performance.
It needs to run well on the Mac desktop, on the web using WASM, and on Android.

**Review Criteria (evaluate in this order):**
1. **Correctness & Edge Cases:** Logic bugs, off-by-one errors, unhandled error states, boundary conditions, and violated invariants.
2. **Concurrency & Resource Safety:** Race conditions, deadlocks, memory/resource leaks, thread-safety violations, or unsafe state sharing.
3. **Architecture & Coupling:** Over-engineered abstractions, hidden side effects, tight coupling, or places where a simpler design would be more reliable.
4. **Performance:** Unnecessary allocations, blocking calls on critical paths, or algorithmic bottlenecks.
5. **Maintainability:** Misleading names, brittle workarounds, or comments that excuse questionable code rather than fixing it.
I am concerned about the size of the GraphEditor.kt file. Can it be refactored or reorganized for better code reuse?

**Output Format:**
- Group findings by severity: **Critical (Must Fix)**, **Major (Should Fix)**, and **Minor (Nitpicks)**.
- For each finding, cite the exact file and line numbers, explain *how* it fails under concrete conditions, and provide a minimal, idiomatic fix.
- Do not summarize what the code already does well—focus strictly on defects, risks, and simplifications.