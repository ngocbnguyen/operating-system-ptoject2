JAVAC ?= javac
SOURCES = src/Config.java src/JobQueue.java src/Race.java checker/TraceChecker.java evidence/Smoke.java

all: build/.compiled

build/.compiled: $(SOURCES)
	mkdir -p build
	$(JAVAC) -source 17 -target 17 -Xlint:all,-options -d build $(SOURCES)
	touch $@
