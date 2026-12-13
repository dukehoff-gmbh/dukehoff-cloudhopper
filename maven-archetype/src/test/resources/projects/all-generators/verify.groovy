// The archetype's pom.xml is filtered when the archetype is built (for the framework and Spring Boot
// versions). Every other Maven expression must reach the generated project unresolved: a resolved
// ${project.build.directory} or ${env.PATH} would carry the paths of the machine that built the
// archetype into every generated project, and into the published archetype.
// basedir is the IT folder; the generated project is project/<artifactId>
def project = new File(basedir, 'project/all-demo')
def pom = new File(project, 'pom.xml').text

def expected = [
    '<workingDirectory>${project.build.directory}/deployment/${generator.id}</workingDirectory>',
    '<PATH>${path.extras}:${env.PATH}</PATH>',
    '<executable>${terraform.executable}</executable>',
]
expected.each { assert pom.contains(it) : "the generated pom.xml lacks ${it}" }

// no path of the build machine: its home, its working directory, its PATH
def leaks = [System.getProperty('user.home'), new File(basedir, '../../..').canonicalPath]
        .findAll { it && it.length() > 1 }
leaks.each { assert !pom.contains(it) : "the generated pom.xml contains the build machine's path ${it}" }
assert !(pom =~ /<PATH>[^<]*:\/(usr|bin|opt)\//) : 'the generated pom.xml contains a resolved PATH'
return true
