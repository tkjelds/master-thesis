!! Notes for the model !! 

These are notes in markdown format not the final entry. 
Do not comment on the usage of bullet points and how they should not be used in the acutal thesis.
This is a thesis about concurrency benchmarking LLM models and tools.

!! END !!
# Background
This section provides the background knowledge needed to understand the topics discussed in this thesis.
It begins with a practical introduction to large language models, focusing on token generation, structure, and how developers use them.
It then examines concurrency in general and in Java in particular, including what makes a concurrent program safe.
Special attention is given to the concurrency errors investigated in this thesis.
Finally, it introduces static analysis, both in general and as a means of finding concurrency errors, with a focus on CodeQL and Infer.

## Large Language Models
Many people may have first encountered large language models in late 2022, when OpenAI publicly released ChatGPT. {citation needed}
In which a user could input a natural language query, and get resulting natural language output, in a way reminiscent of a conversation.
Although 2022 was peoples first introduction to LLMs, the foundational paper, which introduced the Transformer architecture that underpins LLMs, was published in 2017. {citation needed}
The paper's main contribution was to enable parallel training and improve the modeling of long-range relationships across tokens. {citation needed}

### Training and Structure
LLMs are neural networks trained on vast corpora of text, and some are also trained on audio, image, and video data.
When training an LLM, the parameters are adjusted.
These number in the billions for on-device models and in the trillions for frontier-lab models. {citation needed}
A parameter is a learned value in the neural network, such as a weight.
During training, the model adjusts its parameter values to better reflect patterns in the training data.
Before training, the data is preprocessed through a process called tokenization.
Tokenization is the process of splitting tesxt into smaller units and assigning them an ID that models can process.
The process attempts to be as economical as possible wherein tokens are built by starting with individual bytes or characters and iteratively merging the most frequent adjacent pairs, balancing a compact vocabulary against short token sequences, this strategy is called byte-pair-encoding and is frequently used for tokenzisation for llms.
The tokenizer's vocabulary is the set of token units it can represent, with each unit associated with an integer ID.
Each ID is a key into an embedding matrix, which maps the ID to a high-dimensional vector.
During training, the model adjusts these vectors so that tokens used in similar contexts lie closer together in the multidimensional space.
Older precursors of LLMs assigned each ID a single static vector regardless of context, whereas modern Transformer models use self-attention to dynamically update and blend a token vector based on the surrounding tokens. {citation needed}
\\
After pretraining, many language models undergo post-training to make their responses more useful and better aligned with instructions and human preferences, this proces is also called alignment.
This can include supervised fine-tuning on examples of prompts and desired responses, as well as preference-based methods such as reinforcement learning from human feedback. {citation needed}
These methods shape how a model responds, but they do not guarantee that its answers are correct or that generated code is safe.
The specific methods vary between models, and are not always publicly disclosed, especially with models from frontier labsm.
{insert diagram/figure: Illustrative post-training stages, showing supervised fine-tuning and preference-based optimization, with a note that methods vary by model here}

Questions that should be answered:
- What is an LLM in rough terms {done}
    - Neural network
- How does it work, and how is it trained? (This affects the output that is generated.) (done-ish)
    - Trained on a large corpus of data, some of which might be infected with unsafe concurrent code.
- {ai_tag} Describe the Transformer at a high level without implying that all LLMs use an identical architecture.
- {ai_tag} Distinguish pretraining from later instruction tuning or other post-training. {done}
- {ai_tag} Treat possible unsafe code in training data as motivation, not proof that a particular generated bug originated there.
- {ai_tag} Use a code-trained model as an example, while noting that public evidence does not establish the training data of a specific current model.

### Inference and Token Generation
Inference is the process of using a trained model to generate tokens based on preceding tokens, rather than adjusting its parameters through training.
For an LLM, this usually means generating a response one token at a time.
At each step, the model uses the prompt and previously generated tokens to calculate probabilities for possible next tokens, and a decoding method selects one to append to the context.
This process repeats until a stopping condition is met, such as generating an end token or reaching a length limit.
The prompt, available context, and decoding settings can affect the generated tokens.
{insert diagram/figure: Decoder-only LLM inference flow from tokenization and embeddings through Transformer layers to next-token selection and the generation loop here}

Questions that should be answered:
- {ai_tag} Explain tokenization and next-token generation; a token is not necessarily a whole word.
- {ai_tag} Explain how a model represents token sequences and generates a continuation from preceding context. {done}

Input and output tokens describe how tokens are used in an interaction, rather than distinct kinds of tokens.
Distributors of LLM typically charge based on token usage, with different models having different token costs. {citation needed}
Input tokens are supplied to the model as context, including system and user messages and any conversation history included in the request.
Output tokens are generated by the model and may include a final response, a tool call, or intermediate reasoning, depending on the model and interface.

### Messages and Roles
Conversations with language models are often represented as sequences of messages, each marked with a role that identifies its source.
A system message typically contains instructions supplied by the application, while a user message contains the user's request and any context they provide.
Assistant messages contain model-generated responses, and tool messages may contain results returned by external tools.
When a developer interacts with an LLM through an exposed API, a develpoer typically differentiates between message types, System and User.
Here the system message, often contain generalized behaviour that should be consistent across prompts, while the user message is the prompt that we would want resolved.
The exact roles and how they are handled depend on the model and interface.

### Reasoning Models
The models evaluated in this thesis are reasoning models, which are designed to use additional computation during inference before returning a final response.
Depending on the model, this may involve generating intermediate tokens, often called reasoning tokens, before generating the final answer.
These intermediate tokens are not always exposed in the user-facing response, and their format and visibility vary by model and interface.
When interacting with models the degree in which they spend additional computation on reasoning can be set by the user, typically set as low, medium, high, and is generally known as reasoning effort.
This additional processing has been shown to generally improve performance on benchmark, also scaling with reasoning effort. {citation needed}

### Usage, Harnesses and Agents
The dominant method of interacting with LLMs is through a web-chat interface, with multi-turn interaction in a conversational style. {citation needed}
But depending on profession, this might change with specialized tools, such as built-in GUI features in modern applications that allow the user to interact with the application through natural language.
\\
In software development, LLMs are used in several modes, and real tools often combine them.
In chat, the developer describes a problem or pastes code into a conversation and copies the result back into their project.
In inline code completion, an editor integration suggests the next lines based on the surrounding code, without an explicit prompt.
In agentic use, the model is given a task and acts on the project through tools, rather than only returning text.
\\
A coding harness is the program that wraps a model and connects it to the developer's environment.
It supplies the model with tools, such as reading and editing files, searching the repository, and running shell commands, and decides what context is included in each request.
The harness runs an agent loop: the model produces an action, such as a tool call, the harness executes it and returns the result as an observation, and the model uses that observation to choose its next action.
This repeats until the model decides the task is complete or a limit is reached.
In practice this also means that a lot of "hidden" tokens are consumed in the process of finishing a user prompt.
The harness also provides feedback from compilers, linters, and test runs, and is typically where human oversight is applied, for example by requiring approval before commands are run or changes are accepted.
Coding harnesses, such as claude code and github copilot have become increasingly poplular among developers since their introduction, and is now the primary method of interacting with an LLM for software developing. {citation needed}
\\
Tool calling is implemented by the model generating text, not by the model executing anything itself.
The harness sends the model a list of available tools, each with a name, a description, and a parameter schema, together with the conversation.
Providers typically render these definitions into the model's prompt, often alongside the system message, which commonly also holds behavioural instructions and guidance on when to use the tools. {citation needed}
Through post-training, the model learns to respond with a structured tool call, naming a tool and its arguments, instead of ordinary text. {citation needed}
Some models use dedicated special tokens to delimit tool calls, while others emit structured text such as JSON inside a chat template. {citation needed}
The result is appended to the conversation as a tool message, and the model is called again with the extended context.
Some models can emit several tool calls in a single turn, which the harness may execute in parallel. {citation needed}
\\
Developers using these tools commonly provide repository context, inspect the generated output, run tests, and supervise the agent's actions.
Studies of professional use should be read in light of their sample, setting, and representativeness, as findings from one group of developers may not transfer to others.
{cite: professional-use studies}

## Concurrency and concurrency errors
Concurrency is the property of a program that allows several tasks to make progress during overlapping periods of time. {citation needed}
It is commonly distinguished from parallelism, where multiple tasks are executed at the same instant on separate processing units. {citation needed}
A concurrent program may run on a single core by interleaving its tasks, whereas a parallel program requires hardware that can execute them simultaneously.
In practice, the two are often combined, as modern processors have multiple cores and concurrent programs are scheduled across them.
\\
The main motivation for concurrency is to make better use of this hardware and to keep programs responsive while waiting for slow operations, such as disk or network access. {citation needed}
The unit of execution in most concurrent programs is the thread, which is an independent sequence of instructions that shares the memory of the process it belongs to.
Because threads share memory, they can communicate cheaply, but they can also interfere with each other when they access the same data.
The operating system or runtime decides when each thread runs, and a programmer can generally not assume anything about the order in which operations from different threads are interleaved.
Within a single thread, operations follow program order, so if a thread performs the operations a1, a2, and a3, they appear to execute in exactly that order.
Between threads, however, there is no such guarantee, and operations a1, b1, and c1 from three different threads may be interleaved in any order unless the program explicitly constrains it.
To control this, programs use synchronization primitives, such as locks, which allow only one thread at a time to execute a protected section of code, as well as condition variables, semaphores, and atomic variables. {cite: Goetz et al., Java Concurrency in Practice}
Used correctly, these restrict the possible interleavings to those the programmer intended, but used incorrectly they can introduce errors that are hard to reproduce, since they depend on the timing of a particular execution.
Two further concerns are how an object is made visible to other threads, known as safe publication, and how the internal state of a class is kept private so that other threads cannot reach it without going through its synchronization. {cite: Goetz et al., Java Concurrency in Practice}
This subsection introduces the concurrency model of Java, what it means for a program to be thread-safe, and the concurrency errors investigated in this thesis.

Questions that should be answered:
- What is concurrency
    - Threads
    - Locks
    - Other primitives
- {ai_tag} Distinguish concurrency (overlapping progress) from parallelism (simultaneous execution).

### Java memory model
The work done in this thesis is based on generation of concurrent Java class files, therefore it is prudent to get a base understanding of the Java memory model.
Modern compilers may generate instructions in a different order than the one suggested by the source code, or store variables in registers instead of in memory. {cite: Goetz et al., Java Concurrency in Practice, sec. 16.1}
In sequential programming, absent of threads, these optimizations done by the compiler usually do not affect the execution of the program, except to speed up its execution.
But in multi-threaded environments, these optimizations can have an effect on correctness when threads share resources, as we have no guarantee of the interleavings between threads.
The memory model thus creates a set of rules that the JVM follows, which specify when a write to a variable becomes visible to other threads.
\\
In the JMM, a happens-before relationship is a formal guarantee that memory writes performed by one specific statement are visible to another specific statement.
Without a happens-before relation, there are no guarantees in how the JVM might reorder the instructions.
There are many happens-before relations specified by the JMM, some of the most relevant are: {cite: Goetz et al., Java Concurrency in Practice, sec. 16.1.3}
- Program order: each action in a thread happens-before every later action in that same thread.
- Monitor lock: releasing a monitor happens-before every later acquisition of that same monitor, so everything the releasing thread did is visible to the next thread that acquires the lock.
- Volatile variable: a write to a volatile field happens-before every later read of that same field.
- Thread start and join: a call to `Thread.start` happens-before every action in the started thread, and every action in a thread happens-before another thread successfully returns from `Thread.join` on it.
- Transitivity: if A happens-before B, and B happens-before C, then A happens-before C.
\\
Transitivity allows the guarantees to be combined.
Consider the following example, where one thread publishes a value and another waits for it:

```java
class Example {
    private int value = 0;
    private boolean ready = false;      // not volatile

    void writer() {
        value = 42;
        ready = true;
    }

    void reader() {
        while (!ready) { }              // may never terminate
        System.out.println(value);      // may print 0
    }
}
```

Since `ready` is not volatile, there is no happens-before relation between the write in `writer` and the read in `reader`.
The JVM may therefore keep `ready` in a register so the loop never ends, or reorder the two writes so that `ready` becomes visible before `value`, in which case `reader` prints 0. {cite: Goetz et al., Java Concurrency in Practice, sec. 3.1.3}
Declaring `ready` volatile fixes both problems: the volatile write happens-after the write to `value` in program order, the volatile read happens-after the volatile write, and by transitivity the read of `value` is guaranteed to see 42.
\\
These guarantees concern visibility and ordering only, and do not make compound operations atomic.
A volatile field does not prevent two threads from interleaving a read-modify-write such as `count++`, and updates can still be lost, whereas a lock provides both atomicity and visibility. {cite: Goetz et al., Java Concurrency in Practice, sec. 3.1.4}
When two threads access the same variable, at least one access is a write, and the accesses are not ordered by happens-before, the program contains a data race.
\\


Questions that should be answered:
- {ai_tag} Introduce the Java Memory Model and explain happens-before relations, including how program order and synchronization actions constrain visibility and ordering.
- {ai_tag} Explain what synchronization primitives guarantee; visibility alone does not make a compound operation atomic.

### Thread safety
Goetz et al. define thread safety in terms of the correct behavior of a class: "A class is thread-safe if it behaves correctly when accessed from multiple threads, regardless of the scheduling or interleaving of the execution of those threads by the runtime environment, and with no additional synchronization or other coordination on the part of the calling code." {cite: Goetz et al., Java Concurrency in Practice, sec. 2.1}
\\
Correct behavior is here understood as conformance to the specification of the class, which describes its invariants and the post-conditions of its operations.
A thread-safe class is therefore one where no sequence of operations, whether performed sequentially or concurrently by one or more threads, can bring an instance into a state that violates these invariants or post-conditions. {cite: Goetz et al., Java Concurrency in Practice, sec. 2.1}
Without a specification, there is nothing to be correct with respect to, and the notion of thread safety is not well defined.
\\
The definition also places the responsibility for synchronization in the class itself, since clients should not need to add any coordination of their own.
Note, however, that this holds for the individual operations of the class.
A sequence of calls to individually thread-safe methods is not necessarily thread-safe, as another thread may interleave between the calls, which is the case for compound actions such as check-then-act or read-modify-write. {cite: Goetz et al., Java Concurrency in Practice, sec. 2.2}

Questions that should be answered:
- What makes a program thread-safe
    - Definition by goetz
- {ai_tag} Relate thread safety to a class or program's specification and intended usage.
- {ai_tag} Note that individually thread-safe methods do not necessarily make a sequence of calls thread-safe.

### Concurrency errors
Questions that should be answered:
- Concurrency errors
    - Outline the errors we are attempting to find
        - Safe publication
        - Escaping
        - Unsafe lock/unlocks
- {ai_tag} State the target defect set explicitly, distinguishing Java data races from broader race conditions.
- {ai_tag} Consider data races/visibility, atomicity violations, ordering violations/unsafe publication, and progress failures (deadlock, livelock, starvation).
- {ai_tag} Note that these defect categories can overlap, and race freedom does not rule out every concurrency error.
- What is the result of these errors.
- {ai_tag} Give concise consequences such as lost updates, stale or partially initialized state, deadlock, livelock, and starvation.
- {ai_tag} Distinguish safety failures from progress failures; a possible interleaving or long delay alone does not prove a failure occurred.

## Static analysis tools

### Static analysis
Questions that should be answered:
- What is static analysis and how does it differ from other analysis methods?
    - Focus on concurrency analysis; mention model checking using JPF.
- {ai_tag} Explain that static analysis reasons about program representations while dynamic analysis observes executions; testing and analysis are complementary.
- {ai_tag} Introduce soundness, precision, false positives/negatives, and analysis cost, qualifying guarantees by the analysis's assumptions and scope.
- {ai_tag} Briefly introduce dataflow/alias analysis and locksets as approaches used by concurrency analyses.

### Model checking
Questions that should be answered:
- {ai_tag} Clarify that model checking explores executions under a model and bounds; it complements static analysis rather than being the same technique.

### CodeQL
Questions that should be answered:
- How do Infer and CodeQL work?
    - They are very different.
- {ai_tag} Explain CodeQL's query/database model and selected query suites; use a few concurrency query examples without implying exhaustive race or deadlock detection.

### Infer
Questions that should be answered:
- {ai_tag} Explain Infer's compilation-capture workflow and RacerD's focus on likely data races; distinguish it from Infer's separate starvation checks.

### Limitations and comparison
Questions that should be answered:
- {ai_tag} Summarize tool-specific limitations and clarify that no warning is not, by itself, proof of thread safety.
- {ai_tag} For tool comparisons, record versions, query suites/configuration, target bug classes, and runtime so results are interpretable.



# Citations to use:
A taxonomy for Human-LLM interaction modes: An initial exploration.


Starting to write 
