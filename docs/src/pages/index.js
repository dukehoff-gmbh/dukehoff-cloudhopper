import clsx from 'clsx';
import Link from '@docusaurus/Link';
import useDocusaurusContext from '@docusaurus/useDocusaurusContext';
import Layout from '@theme/Layout';
import CodeBlock from '@theme/CodeBlock';
import Heading from '@theme/Heading';
import HomepageFeatures from '@site/src/components/HomepageFeatures';
import HopSvg from '@site/static/img/hop.svg';

import styles from './index.module.css';

const VERSION = '1.15.0';

const EXAMPLE = `public class HelloFunction {

    @Function(name = "hello")
    @HttpTrigger(method = "GET",
            path = "/hello/{name}")
    public String hello(
            @PathParam String name) {
        return "hello " + name;
    }
}`;

// doc: the platform page; native: a GraalVM native image is supported (docs/guides/native-images.md)
const TARGETS = [
  {profile: 'aws-terraform', name: 'AWS Lambda', note: 'API Gateway, EventBridge, SQS, S3', doc: '/docs/platforms/aws', native: true},
  {profile: 'azure-terraform', name: 'Azure Functions', note: 'HTTP, timer, queue and blob triggers', doc: '/docs/platforms/azure'},
  {profile: 'gcp-terraform', name: 'Google Cloud Functions', note: 'API Gateway, Cloud Scheduler, Pub/Sub, Cloud Storage', doc: '/docs/platforms/gcp'},
  // preview: on main, not in the release VERSION; remove `preview` with the release that contains it
  {profile: 'gcp-cloudrun', name: 'Google Cloud Run', note: 'Services per identity, Eventarc, Cloud Scheduler', doc: '/docs/platforms/gcp-cloudrun', native: true, preview: true},
  {profile: 'scaleway-terraform', name: 'Scaleway', note: 'Serverless Containers, cron and SQS triggers', doc: '/docs/platforms/scaleway', native: true},
  {profile: 'knative', name: 'Knative', note: 'Helm chart, PingSource, Kafka', doc: '/docs/platforms/knative', native: true},
  {profile: 'springboot-http', name: 'Spring Boot', note: 'Your own servers', doc: '/docs/platforms/springboot', native: true},
];

const MATRIX = '/docs/platforms/generator-overview#support-matrix';

const STEPS = [
  {
    title: 'Annotate a plain method',
    text: (
      <>
        <code>@Function</code> plus a trigger. No cloud SDK, no handler
        interface, no vendor types in your code.
      </>
    ),
  },
  {
    title: 'Pick the target in the build',
    text: (
      <>
        An annotation processor generates handler classes, Terraform and the API
        description for the profile you build: <code>mvn install -Paws-terraform,aws-native</code>,
        as a GraalVM native image that starts in milliseconds.
      </>
    ),
  },
  {
    title: 'Deploy, compare, move',
    text: (
      <>
        <code>terraform apply</code> the generated configuration. To change
        providers, build with another profile. The code stays the same.
      </>
    ),
  },
];

const ARCHETYPE = `mvn archetype:generate \\
  -DarchetypeGroupId=eu.cloudhopper.mc \\
  -DarchetypeArtifactId=cloudhopper-maven-archetype-core \\
  -DarchetypeVersion=${VERSION} \\
  -DgroupId=com.example -DartifactId=my-function \\
  -DgeneratorIds=aws-terraform,gcp-terraform,azure-terraform,springboot-http`;

function Hero() {
  return (
    <header className={styles.hero}>
      <div className={clsx('container', styles.heroGrid)}>
        <div className={styles.heroText}>
          <p className={styles.eyebrow}>
            <span className={styles.dot} aria-hidden="true" />
            Version {VERSION} on Maven Central
          </p>
          <Heading as="h1" className={styles.heroTitle}>
            Write once, run anywhere. <span className={styles.accent}>Revisited.</span>
          </Heading>
          <p className={styles.heroLead}>
            Write plain Java methods. Cloudhopper generates the handlers and
            deployment files for your target. Change a Maven profile to build
            for another cloud or run on your own servers.
          </p>
          <div className={styles.buttons}>
            <Link className={clsx('button button--lg', styles.buttonPrimary)} to="/docs/guides/quickstart">
              Get started locally
            </Link>
            <Link className={clsx('button button--lg', styles.buttonGhost)} to={MATRIX}>
              Compare platforms
            </Link>
          </div>
          <p className={styles.heroHint}>
            About 2 minutes · Java 21+ and Maven 3.8+ · No cloud account required
          </p>
        </div>
        <div className={styles.heroVisual}>
          <HopSvg className={styles.mascot} role="img" aria-label="The Cloudhopper grasshopper jumping between clouds" />
          <div className={styles.window}>
            <div className={styles.windowBar} aria-hidden="true">
              <span /><span /><span />
              <em>HelloFunction.java</em>
            </div>
            <CodeBlock language="java" className={styles.windowCode}>{EXAMPLE}</CodeBlock>
          </div>
        </div>
      </div>
    </header>
  );
}

const NUMBERS = ['no', 'one', 'two', 'three', 'four', 'five', 'six', 'seven', 'eight', 'nine', 'ten'];

/** "One codebase, six targets" from TARGETS, with the previews apart from the released ones. */
function targetsKicker() {
  const released = TARGETS.filter((t) => !t.preview).length;
  const previews = TARGETS.length - released;
  return `One codebase, ${NUMBERS[released] ?? released} targets`
    + (previews === 0 ? '' : previews === 1 ? ' and a preview' : ` and ${NUMBERS[previews] ?? previews} previews`);
}

function Targets() {
  return (
    <section className={styles.targets} aria-labelledby="targets-title">
      <div className="container">
        <p id="targets-title" className={styles.kicker}>{targetsKicker()}</p>
        <ul className={styles.targetList}>
          {TARGETS.map((t) => (
            <li key={t.profile}>
              <Link to={t.doc} className={styles.target}>
                <span className={styles.targetName}>
                  {t.name}
                  {t.preview && <span className={styles.targetPreview}>Preview</span>}
                </span>
                <code className={styles.targetProfile}>-P{t.profile}</code>
                <span className={styles.targetNote}>{t.note}</span>
                <span className={styles.targetRuntime}>{t.native ? 'JVM · native image' : 'JVM'}</span>
              </Link>
            </li>
          ))}
          {/* not a target: not counted in the kicker */}
          <li>
            <Link to="/docs/guides/customizing-targets" className={clsx(styles.target, styles.targetOwn)}>
              <span className={styles.targetName}>Build your own target</span>
              <span className={styles.targetNote}>
                Change what a target generates, or write a generator for another platform.
              </span>
            </Link>
          </li>
        </ul>
        <p className={styles.targetCompare}>
          <Link className={clsx('button', styles.buttonOutline)} to={MATRIX}>
            Compare supported platforms
          </Link>
        </p>
        <p className={styles.targetFootnote}>
          Every target declares which annotations and attributes it supports. The
          same declarations produce the comparison table, the build warnings for
          anything a target ignores, and the choice of compatibility tests (TCK)
          each target runs.
        </p>
        <p className={styles.targetFootnote}>
          A <Link to="/docs/guides/native-images">GraalVM native image</Link> starts
          in milliseconds instead of seconds, with a fraction of the memory.
        </p>
      </div>
    </section>
  );
}

function HowItWorks() {
  return (
    <section className={styles.section} aria-labelledby="how-title">
      <div className="container">
        <Heading as="h2" id="how-title" className={styles.sectionTitle}>
          How it works
        </Heading>
        <ol className={styles.steps}>
          {STEPS.map((s, i) => (
            <li key={s.title} className={styles.step}>
              <span className={styles.stepNumber} aria-hidden="true">{String(i + 1).padStart(2, '0')}</span>
              <Heading as="h3" className={styles.stepTitle}>{s.title}</Heading>
              <p>{s.text}</p>
            </li>
          ))}
        </ol>
      </div>
    </section>
  );
}

function Install() {
  return (
    <section className={clsx(styles.section, styles.install)} aria-labelledby="install-title">
      <div className={clsx('container', styles.installGrid)}>
        <div>
          <Heading as="h2" id="install-title" className={styles.sectionTitle}>
            From an empty folder to a deployed function
          </Heading>
          <p className={styles.installText}>
            The archetype creates a project with an example function and a Maven
            profile per target. The quickstart walks you through building and
            deploying it.
          </p>
          <Link className={clsx('button button--lg', styles.buttonPrimary)} to="/docs/guides/quickstart">
            Open the quickstart
          </Link>
        </div>
        <div className={styles.installCode}>
          <CodeBlock language="bash">{ARCHETYPE}</CodeBlock>
        </div>
      </div>
    </section>
  );
}

function LicenseAndMaker() {
  return (
    <section className={clsx(styles.section, styles.sectionAlt)}>
      <div className={clsx('container', styles.twoCol)}>
        <div>
          <Heading as="h2" className={styles.smallTitle}>Open source, and the output is yours</Heading>
          <p>
            Dukehoff Cloudhopper is licensed under the GNU General Public License,
            version 3, with the Classpath Exception and a Generator Output
            Exception. Everything it generates for your project, such as handler
            classes, Terraform and API descriptions, you may use, modify and
            distribute under terms of your choice.
          </p>
          <Link href="https://github.com/dukehoff-gmbh/dukehoff-cloudhopper/blob/main/LICENSE-EXCEPTIONS">
            Read the exceptions
          </Link>
        </div>
        <div>
          <Heading as="h2" className={styles.smallTitle}>Built by Dukehoff GmbH</Heading>
          <p>
            Dukehoff Cloudhopper is developed by Dukehoff GmbH near Munich. If you
            want help moving Java services to serverless, between cloud providers
            or onto your own servers, talk to us.
          </p>
          <Link href="https://dukehoff.com/en/contact/">Contact Dukehoff</Link>
        </div>
      </div>
    </section>
  );
}

export default function Home() {
  const {siteConfig} = useDocusaurusContext();
  return (
    <Layout title="Open Source Serverless Java Framework" description={siteConfig.customFields.description}>
      <Hero />
      <main>
        <Targets />
        <HowItWorks />
        <HomepageFeatures />
        <Install />
        <LicenseAndMaker />
      </main>
    </Layout>
  );
}
